package com.mockwallet.webhook.service;

import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.outbox.ClaimedEvent;
import com.mockwallet.infrastructure.outbox.OutboxDeliveries;
import com.mockwallet.infrastructure.outbox.OutboxDestination;
import com.mockwallet.infrastructure.outbox.OutboxRelay;
import com.mockwallet.webhook.entity.WebhookEndpoint;
import com.mockwallet.webhook.repository.WebhookEndpointRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Delivers WEBHOOK outbox rows to merchant endpoints, with the Task 16 relay steps:
 * <ol>
 *   <li>claim (short transaction, FOR UPDATE SKIP LOCKED) and read the endpoints;</li>
 *   <li>for each row, NO transaction open: re-check the URL (DNS rebinding), decrypt the secret,
 *       sign, POST. The whole batch is sent concurrently (sendAsync) with short timeouts, so one
 *       batch lasts about one request-timeout, far below the outbox stuck-row timeout;</li>
 *   <li>record (short transaction): delivered = 2xx only. Otherwise attempts + 1 with exponential
 *       backoff (FAILED after max-attempts) and the endpoint's consecutive_failures + 1; the
 *       endpoint switches itself off at disable-after-failures.</li>
 * </ol>
 * Redirects are not followed (SSRF), response bodies are discarded, secrets are never logged.
 */
@Slf4j
@Component
public class WebhookDispatcher {

    static final String USER_AGENT = "MockWallet-Webhooks/1.0";

    private final OutboxDeliveries deliveries;
    private final WebhookEndpointRepository endpoints;
    private final UserQueryService userQueryService;
    private final WebhookSecretCipher cipher;
    private final WebhookUrlGuard urlGuard;
    private final WebhookProperties properties;
    private final TransactionTemplate tx;
    private final HttpClient http;
    private final Clock clock;

    @Autowired
    public WebhookDispatcher(OutboxDeliveries deliveries, WebhookEndpointRepository endpoints,
                             UserQueryService userQueryService, WebhookSecretCipher cipher,
                             WebhookUrlGuard urlGuard, WebhookProperties properties,
                             PlatformTransactionManager transactionManager) {
        this(deliveries, endpoints, userQueryService, cipher, urlGuard, properties, transactionManager, Clock.systemUTC());
    }

    WebhookDispatcher(OutboxDeliveries deliveries, WebhookEndpointRepository endpoints,
                      UserQueryService userQueryService, WebhookSecretCipher cipher,
                      WebhookUrlGuard urlGuard, WebhookProperties properties,
                      PlatformTransactionManager transactionManager, Clock clock) {
        this.deliveries = deliveries;
        this.endpoints = endpoints;
        this.userQueryService = userQueryService;
        this.cipher = cipher;
        this.urlGuard = urlGuard;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.http = HttpClient.newBuilder()
                .connectTimeout(properties.dispatcher().connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    /**
     * Snapshot of an endpoint taken in the claim transaction. active = the endpoint is on AND its
     * owner is still an ACTIVE MERCHANT (a merchant demoted to USER, or locked, gets nothing more;
     * the endpoints resume if the role comes back).
     */
    private record Target(UUID id, String url, String secretEncrypted, String previousSecretEncrypted,
                          Instant previousSecretExpiresAt, boolean active) {
        static Target of(WebhookEndpoint e, boolean ownerIsActiveMerchant) {
            return new Target(e.getId(), e.getUrl(), e.getSecretEncrypted(), e.getPreviousSecretEncrypted(),
                    e.getPreviousSecretExpiresAt(), e.isActive() && ownerIsActiveMerchant);
        }
    }

    private enum Kind { DELIVERED, FAILED, DROPPED }

    private record Outcome(ClaimedEvent event, Kind kind, String error) {
    }

    private record InFlight(ClaimedEvent event, CompletableFuture<HttpResponse<Void>> response) {
    }

    /** @return how many rows were claimed (a full batch means more may be waiting) */
    public int dispatchBatch() {
        return dispatchBatch(properties.dispatcher().batchSize());
    }

    int dispatchBatch(int batchSize) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "WebhookDispatcher must not run inside a transaction: HTTP calls would hold row locks");
        WebhookProperties.Dispatcher cfg = properties.dispatcher();

        // 1. Claim + endpoint snapshot (short transactions)
        List<ClaimedEvent> claimed = deliveries.claim(OutboxDestination.WEBHOOK, batchSize);
        if (claimed.isEmpty()) {
            return 0;
        }
        List<UUID> endpointIds = claimed.stream().map(ClaimedEvent::webhookEndpointId).distinct().toList();
        Map<UUID, Target> targets = tx.execute(s -> endpoints.findAllById(endpointIds).stream()
                .map(e -> Target.of(e, userQueryService.isActiveMerchant(e.getUserId())))
                .collect(Collectors.toMap(Target::id, Function.identity())));

        // 2. Send, no transaction open
        List<Outcome> outcomes = new ArrayList<>();
        List<InFlight> inFlight = new ArrayList<>();
        for (ClaimedEvent event : claimed) {
            Target target = targets.get(event.webhookEndpointId());
            if (target == null || !target.active()) {
                outcomes.add(new Outcome(event, Kind.DROPPED, "Endpoint disabled or deleted, or owner no longer a merchant"));
                continue;
            }
            try {
                URI uri = urlGuard.validateBeforeSend(target.url());   // DNS again: rebinding
                String secret = cipher.decrypt(target.secretEncrypted(), target.id());
                Instant now = clock.instant();
                long timestamp = now.getEpochSecond();
                HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                        .timeout(cfg.requestTimeout())
                        .header("Content-Type", "application/json")
                        .header("User-Agent", USER_AGENT)
                        .header(WebhookSigner.EVENT_ID_HEADER, event.id().toString())
                        .header(WebhookSigner.TIMESTAMP_HEADER, Long.toString(timestamp))
                        .header(WebhookSigner.SIGNATURE_HEADER, WebhookSigner.sign(secret, timestamp, event.payload()));
                if (target.previousSecretEncrypted() != null && now.isBefore(target.previousSecretExpiresAt())) {
                    // Grace period after a rotation: also sign with the old secret.
                    String previous = cipher.decrypt(target.previousSecretEncrypted(), target.id());
                    builder.header(WebhookSigner.PREVIOUS_SIGNATURE_HEADER,
                            WebhookSigner.sign(previous, timestamp, event.payload()));
                }
                HttpRequest request = builder
                        .POST(HttpRequest.BodyPublishers.ofString(event.payload(), StandardCharsets.UTF_8))
                        .build();
                inFlight.add(new InFlight(event, http.sendAsync(request, HttpResponse.BodyHandlers.discarding())));
            } catch (WebhookUrlRejectedException e) {
                outcomes.add(new Outcome(event, Kind.FAILED, "Blocked before sending: " + e.getMessage()));
            } catch (RuntimeException e) {
                outcomes.add(new Outcome(event, Kind.FAILED, e.getClass().getSimpleName()));   // e.g. undecryptable secret
            }
        }
        long deadline = System.nanoTime() + cfg.requestTimeout().plusSeconds(2).toNanos();
        for (InFlight f : inFlight) {
            outcomes.add(await(f, deadline));
        }

        // 3. Record (short transaction)
        int[] counts = new int[3];
        tx.executeWithoutResult(s -> {
            for (Outcome o : outcomes) {
                record(o, cfg);
                counts[o.kind().ordinal()]++;
            }
        });
        if (counts[1] > 0 || counts[2] > 0) {
            log.warn("Webhooks: {} delivered, {} failed (retry with backoff), {} dropped (endpoint disabled/deleted)",
                    counts[0], counts[1], counts[2]);
        }
        return claimed.size();
    }

    private Outcome await(InFlight f, long deadline) {
        try {
            HttpResponse<Void> response = f.response().get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return new Outcome(f.event(), Kind.DELIVERED, null);
            }
            String hint = status >= 300 && status < 400 ? " (redirects are not followed)" : "";
            return new Outcome(f.event(), Kind.FAILED, "HTTP " + status + hint);
        } catch (TimeoutException e) {
            f.response().cancel(true);
            return new Outcome(f.event(), Kind.FAILED, "Timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(f.event(), Kind.FAILED, "Interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            String error = cause instanceof HttpTimeoutException ? "Timeout"
                    : "Connection failed: " + (cause == null ? "unknown" : cause.getClass().getSimpleName());
            return new Outcome(f.event(), Kind.FAILED, error);
        }
    }

    private void record(Outcome o, WebhookProperties.Dispatcher cfg) {
        ClaimedEvent event = o.event();
        UUID endpointId = event.webhookEndpointId();
        switch (o.kind()) {
            case DELIVERED -> {
                deliveries.markDelivered(event);
                endpoints.recordSuccess(endpointId);
            }
            case FAILED -> {
                Duration delay = OutboxRelay.backoff(event.attempts() + 1, cfg.baseBackoff(), cfg.maxBackoff(),
                        ThreadLocalRandom.current().nextDouble());
                deliveries.markFailed(event, cfg.maxAttempts(), delay, o.error());
                List<Integer> failures = endpoints.recordFailure(endpointId, properties.disableAfterFailures());
                if (!failures.isEmpty() && failures.get(0) == properties.disableAfterFailures()) {
                    log.warn("Webhook endpoint {} disabled after {} consecutive failed deliveries",
                            endpointId, properties.disableAfterFailures());
                }
            }
            // Not the endpoint's fault (it is off or gone): FAILED at once, counters untouched.
            case DROPPED -> deliveries.markFailed(event, 1, Duration.ZERO, o.error());
        }
    }
}

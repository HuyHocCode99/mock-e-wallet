package com.mockwallet.webhook.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.outbox.OutboxDestination;
import com.mockwallet.infrastructure.outbox.OutboxEvent;
import com.mockwallet.infrastructure.outbox.OutboxEventRepository;
import com.mockwallet.infrastructure.outbox.OutboxPublisher;
import com.mockwallet.infrastructure.outbox.OutboxStatus;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.notification.NotificationSender;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.TransferService;
import com.mockwallet.webhook.MerchantSignatureVerifier;
import com.mockwallet.webhook.entity.WebhookEndpoint;
import com.mockwallet.webhook.repository.WebhookEndpointRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Merchant webhooks end to end on the test DB: API -> payment -> WEBHOOK outbox row -> dispatcher
 * -> a real HTTP server (com.sun.net.httpserver, JDK built-in) playing the merchant, which verifies
 * the signature with the documented MerchantSignatureVerifier.
 * Test profile: http allowed and literal 127.0.0.1 exempt from the SSRF guard (localhost, 10.x ... stay blocked).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class WebhookIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired JwtService jwtService;
    @Autowired CashService cashService;
    @Autowired TransferService transferService;
    @Autowired OutboxEventRepository outbox;
    @Autowired WebhookEndpointRepository endpoints;
    @Autowired WebhookDispatcher dispatcher;
    @Autowired MerchantWebhookService webhookService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    @MockBean OutboxPublisher publisher;               // same mocks as the outbox tests = one shared context
    @MockBean NotificationSender notificationSender;

    record Received(String path, String eventId, String timestamp, String signature, String previousSignature,
                    byte[] body) {
    }

    HttpServer merchantServer;
    final BlockingQueue<Received> received = new LinkedBlockingQueue<>();
    final AtomicInteger responseStatus = new AtomicInteger(200);
    String hookUrl;

    RegisterResponse merchant;
    RegisterResponse customer;
    String merchantBearer;

    @BeforeEach
    void setUp() throws IOException {
        merchantServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        merchantServer.createContext("/", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            received.add(new Received(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("X-Event-Id"),
                    exchange.getRequestHeaders().getFirst("X-Timestamp"),
                    exchange.getRequestHeaders().getFirst("X-Signature"),
                    exchange.getRequestHeaders().getFirst("X-Signature-Previous"), body));
            int code = responseStatus.get();
            if (code >= 300 && code < 400) {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + merchantServer.getAddress().getPort() + "/elsewhere");
            }
            exchange.sendResponseHeaders(code, -1);
            exchange.close();
        });
        merchantServer.start();
        hookUrl = "http://127.0.0.1:" + merchantServer.getAddress().getPort() + "/hook";

        // Older WEBHOOK rows of earlier tests must not be claimed instead of the row under test.
        jdbc.update("UPDATE outbox_events SET status = 'FAILED' WHERE destination = 'WEBHOOK' AND status IN ('PENDING', 'PROCESSING')");

        merchant = register("Shop");
        customer = register("Customer");
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                users.findById(merchant.userId()).orElseThrow().setRole(UserRole.MERCHANT));
        merchantBearer = "Bearer " + jwtService.issue(merchant.userId(), "MERCHANT").token();
        cashService.cashIn(new CashCommand(customer.userId(), new java.math.BigDecimal("1000"), null, "seed", key()));
    }

    @AfterEach
    void tearDown() {
        merchantServer.stop(0);
    }

    // ------------------------------------------------------------------ API

    @Test
    void secretIsShownOnceStoredEncryptedAndNeverReplayed() throws Exception {
        String idempotencyKey = key();
        JsonNode created = json(mvc.perform(post("/api/v1/merchant/webhooks")
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"" + hookUrl + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString());
        String secret = created.at("/data/secret").asText();
        UUID id = UUID.fromString(created.at("/data/endpoint/id").asText());
        assertThat(secret).startsWith("whsec_");

        WebhookEndpoint stored = endpoints.findById(id).orElseThrow();
        assertThat(stored.getSecretEncrypted()).startsWith("v1:").doesNotContain(secret);

        // Retry of the same request: same endpoint, but the secret is NOT in the replay
        mvc.perform(post("/api/v1/merchant/webhooks")
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"" + hookUrl + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.data.endpoint.id").value(id.toString()))
                .andExpect(jsonPath("$.data.secret").doesNotExist());
        String keyRow = jdbc.queryForObject("SELECT response_body::text FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ?",
                String.class, merchant.userId(), idempotencyKey);
        assertThat(keyRow).doesNotContain(secret);

        String list = mvc.perform(get("/api/v1/merchant/webhooks").header("Authorization", merchantBearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).contains(id.toString()).doesNotContain(secret).doesNotContain("v1:");
        assertThat(endpoints.findAll()).hasSizeGreaterThan(0);
    }

    @Test
    void internalUrlsAreRejected() throws Exception {
        int port = merchantServer.getAddress().getPort();
        for (String url : List.of("http://localhost:" + port + "/hook", "http://10.0.0.5/hook", "http://192.168.1.10/hook",
                "http://169.254.169.254/latest/meta-data/", "http://[::1]/hook", "http://0.0.0.0/hook",
                "https://user:pass@127.0.0.1/hook", "ftp://127.0.0.1/hook")) {
            mvc.perform(post("/api/v1/merchant/webhooks")
                            .header("Authorization", merchantBearer).header("X-Idempotency-Key", key())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"" + url + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("WEBHOOK_URL_REJECTED"));
        }
        assertThat(endpoints.findByUserIdOrderByCreatedAtAsc(merchant.userId())).isEmpty();
    }

    @Test
    void onlyActiveMerchantsInTheDatabaseCanManageWebhooks() throws Exception {
        String userBearer = "Bearer " + jwtService.issue(customer.userId(), "USER").token();
        mvc.perform(get("/api/v1/merchant/webhooks").header("Authorization", userBearer)).andExpect(status().isForbidden());

        // A MERCHANT token whose role was removed in the DB meanwhile (layer 3)
        String staleBearer = "Bearer " + jwtService.issue(customer.userId(), "MERCHANT").token();
        mvc.perform(get("/api/v1/merchant/webhooks").header("Authorization", staleBearer)).andExpect(status().isForbidden());
    }

    @Test
    void adminTurnsAUserIntoAMerchantButNeverIntoAnAdmin() throws Exception {
        RegisterResponse admin = register("Admin");
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                users.findById(admin.userId()).orElseThrow().setRole(UserRole.ADMIN));
        String adminBearer = "Bearer " + jwtService.issue(admin.userId(), "ADMIN").token();

        mvc.perform(post("/api/v1/admin/users/{id}/role", customer.userId())
                        .header("Authorization", adminBearer).header("X-Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"MERCHANT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("MERCHANT"));
        mvc.perform(post("/api/v1/admin/users/{id}/role", customer.userId())
                        .header("Authorization", adminBearer).header("X-Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ delivery

    @Test
    void paymentToTheMerchantIsDeliveredSignedAndTheMerchantCanVerifyIt() throws Exception {
        Created ep = createEndpoint();
        UUID txId = pay("250");

        List<OutboxEvent> rows = outbox.findByAggregateId(txId);
        assertThat(rows).extracting(OutboxEvent::getDestination)
                .containsExactlyInAnyOrder(OutboxDestination.RABBITMQ, OutboxDestination.WEBHOOK);
        OutboxEvent webhookRow = webhookRow(txId);
        assertThat(webhookRow.getWebhookEndpointId()).isEqualTo(ep.id());
        JsonNode data = webhookRow.getPayload().get("data");
        assertThat(data.get("direction").asText()).isEqualTo("IN");
        assertThat(data.has("recipients")).isFalse();                          // no other user's id
        assertThat(webhookRow.getPayload().toString()).doesNotContain(customer.userId().toString(), customer.phone());

        assertThat(dispatcher.dispatchBatch(1)).isEqualTo(1);

        Received r = received.poll(5, TimeUnit.SECONDS);
        assertThat(r).isNotNull();
        assertThat(r.path()).isEqualTo("/hook");
        assertThat(r.eventId()).isEqualTo(webhookRow.getId().toString());
        assertThat(MerchantSignatureVerifier.verify(ep.secret(), r.timestamp(), r.signature(), r.body(), Instant.now())).isTrue();
        // Same bytes but body altered / an old timestamp: rejected by the merchant
        byte[] altered = new String(r.body(), StandardCharsets.UTF_8).replace("250.0000", "999.0000").getBytes(StandardCharsets.UTF_8);
        assertThat(MerchantSignatureVerifier.verify(ep.secret(), r.timestamp(), r.signature(), altered, Instant.now())).isFalse();
        assertThat(MerchantSignatureVerifier.verify(ep.secret(), r.timestamp(), r.signature(), r.body(),
                Instant.now().plusSeconds(600))).isFalse();

        assertThat(outbox.findById(webhookRow.getId()).orElseThrow().getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        WebhookEndpoint after = endpoints.findById(ep.id()).orElseThrow();
        assertThat(after.getLastSuccessAt()).isNotNull();
        assertThat(after.getConsecutiveFailures()).isZero();
    }

    @Test
    void serverErrorIsRetriedWithBackoffThenDelivered() throws Exception {
        Created ep = createEndpoint();
        UUID rowId = webhookRow(pay("10")).getId();
        responseStatus.set(500);

        dispatcher.dispatchBatch(1);

        OutboxEvent failed = outbox.findById(rowId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failed.getAttempts()).isEqualTo(1);
        assertThat(failed.getLastError()).isEqualTo("HTTP 500");
        assertThat(failed.getNextAttemptAt()).isAfter(Instant.now().plusSeconds(2));   // base 5 s, -20% at worst
        WebhookEndpoint afterFailure = endpoints.findById(ep.id()).orElseThrow();
        assertThat(afterFailure.getConsecutiveFailures()).isEqualTo(1);
        assertThat(afterFailure.getLastFailureAt()).isNotNull();

        responseStatus.set(200);
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() WHERE id = ?", rowId);   // instead of waiting 5 s
        dispatcher.dispatchBatch(1);

        assertThat(received).hasSize(2);
        OutboxEvent delivered = outbox.findById(rowId).orElseThrow();
        assertThat(delivered.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(delivered.getAttempts()).isEqualTo(1);
        assertThat(endpoints.findById(ep.id()).orElseThrow().getConsecutiveFailures()).isZero();   // reset by the success
    }

    @Test
    void redirectsAreNotFollowed() throws Exception {
        createEndpoint();
        UUID rowId = webhookRow(pay("10")).getId();
        responseStatus.set(302);

        dispatcher.dispatchBatch(1);

        assertThat(received).hasSize(1);   // only /hook: the redirect target /elsewhere was never called
        assertThat(received.peek().path()).isEqualTo("/hook");
        assertThat(outbox.findById(rowId).orElseThrow().getLastError()).isEqualTo("HTTP 302 (redirects are not followed)");
    }

    @Test
    void endpointTurnsItselfOffAfterTenConsecutiveFailures() throws Exception {
        Created ep = createEndpoint();
        UUID first = webhookRow(pay("10")).getId();
        UUID second = webhookRow(pay("11")).getId();
        jdbc.update("UPDATE webhook_endpoints SET consecutive_failures = 9 WHERE id = ?", ep.id());
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() + interval '1 hour' WHERE id = ?", second);
        responseStatus.set(500);

        dispatcher.dispatchBatch(1);   // 10th consecutive failure

        WebhookEndpoint off = endpoints.findById(ep.id()).orElseThrow();
        assertThat(off.isActive()).isFalse();
        assertThat(off.getConsecutiveFailures()).isEqualTo(10);
        assertThat(outbox.findById(first).orElseThrow().getAttempts()).isEqualTo(1);

        // The delivery still queued for it is dropped without calling the merchant...
        received.clear();
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() WHERE id = ?", second);
        dispatcher.dispatchBatch(1);
        assertThat(received).isEmpty();
        OutboxEvent dropped = outbox.findById(second).orElseThrow();
        assertThat(dropped.getStatus()).isEqualTo(OutboxStatus.FAILED);
        assertThat(dropped.getLastError()).isEqualTo("Endpoint disabled or deleted, or owner no longer a merchant");

        // ...and new payments no longer create deliveries for it.
        UUID later = pay("12");
        assertThat(outbox.findByAggregateId(later)).extracting(OutboxEvent::getDestination)
                .containsExactly(OutboxDestination.RABBITMQ);
    }

    @Test
    void sendTimeCheckBlocksAnEndpointThatNowPointsInside() throws Exception {
        Created ep = createEndpoint();
        // As if the registered name now resolved to loopback (DNS rebinding): localhost is not exempt.
        jdbc.update("UPDATE webhook_endpoints SET url = ? WHERE id = ?",
                "http://localhost:" + merchantServer.getAddress().getPort() + "/hook", ep.id());
        UUID rowId = webhookRow(pay("10")).getId();

        dispatcher.dispatchBatch(1);

        assertThat(received).isEmpty();
        assertThat(outbox.findById(rowId).orElseThrow().getLastError()).startsWith("Blocked before sending");
        assertThat(endpoints.findById(ep.id()).orElseThrow().getConsecutiveFailures()).isEqualTo(1);
    }

    @Test
    void rotatedSecretSignsTheNextDelivery() throws Exception {
        Created ep = createEndpoint();
        JsonNode rotated = json(mvc.perform(post("/api/v1/merchant/webhooks/{id}/rotate-secret", ep.id())
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String newSecret = rotated.at("/data/secret").asText();
        assertThat(newSecret).startsWith("whsec_").isNotEqualTo(ep.secret());

        webhookRow(pay("10"));
        dispatcher.dispatchBatch(1);

        Received r = received.poll(5, TimeUnit.SECONDS);
        assertThat(r).isNotNull();
        assertThat(MerchantSignatureVerifier.verify(newSecret, r.timestamp(), r.signature(), r.body(), Instant.now())).isTrue();
        assertThat(MerchantSignatureVerifier.verify(ep.secret(), r.timestamp(), r.signature(), r.body(), Instant.now())).isFalse();
        // Default grace period (24 h): the old secret still verifies, through X-Signature-Previous.
        assertThat(rotated.at("/data/endpoint/previousSecretExpiresAt").asText()).isNotBlank();
        assertThat(MerchantSignatureVerifier.verify(ep.secret(), r.timestamp(), r.previousSignature(), r.body(), Instant.now())).isTrue();
        assertThat(MerchantSignatureVerifier.verifyAny(ep.secret(), r.timestamp(), r.signature(), r.previousSignature(),
                r.body(), Instant.now())).isTrue();
        assertThat(MerchantSignatureVerifier.verifyAny(newSecret, r.timestamp(), r.signature(), r.previousSignature(),
                r.body(), Instant.now())).isTrue();

        // Other merchants cannot rotate (or even see) it.
        RegisterResponse other = register("OtherShop");
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                users.findById(other.userId()).orElseThrow().setRole(UserRole.MERCHANT));
        mvc.perform(post("/api/v1/merchant/webhooks/{id}/rotate-secret", ep.id())
                        .header("Authorization", "Bearer " + jwtService.issue(other.userId(), "MERCHANT").token())
                        .header("X-Idempotency-Key", key()))
                .andExpect(status().isNotFound());
    }

    @Test
    void rotationWithoutGraceCutsTheOldSecretOffAndGraceIsBounded() throws Exception {
        Created ep = createEndpoint();
        String secret1 = rotate(ep.id(), 24).at("/data/secret").asText();      // ep.secret() kept 24 h
        JsonNode second = rotate(ep.id(), 0);                                 // leaked? cut off now
        String secret2 = second.at("/data/secret").asText();
        assertThat(second.at("/data/endpoint/previousSecretExpiresAt").isNull()).isTrue();

        webhookRow(pay("10"));
        dispatcher.dispatchBatch(1);
        Received r = received.poll(5, TimeUnit.SECONDS);
        assertThat(r).isNotNull();
        assertThat(r.previousSignature()).isNull();
        assertThat(MerchantSignatureVerifier.verify(secret2, r.timestamp(), r.signature(), r.body(), Instant.now())).isTrue();
        assertThat(MerchantSignatureVerifier.verifyAny(secret1, r.timestamp(), r.signature(), null, r.body(), Instant.now())).isFalse();

        for (String bad : List.of("-1", "73")) {
            mvc.perform(post("/api/v1/merchant/webhooks/{id}/rotate-secret", ep.id()).param("graceHours", bad)
                            .header("Authorization", merchantBearer).header("X-Idempotency-Key", key()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
    }

    @Test
    void aDisabledEndpointCanBeEnabledAgainByItsMerchant() throws Exception {
        Created ep = createEndpoint();
        jdbc.update("UPDATE webhook_endpoints SET is_active = FALSE, consecutive_failures = 10 WHERE id = ?", ep.id());
        assertThat(outbox.findByAggregateId(pay("10"))).extracting(OutboxEvent::getDestination)
                .containsExactly(OutboxDestination.RABBITMQ);   // off: nothing queued

        String k = key();
        mvc.perform(post("/api/v1/merchant/webhooks/{id}/enable", ep.id())
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", k))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.consecutiveFailures").value(0));
        mvc.perform(post("/api/v1/merchant/webhooks/{id}/enable", ep.id())
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", k))
                .andExpect(status().isOk()).andExpect(header().string("X-Idempotency-Replayed", "true"));

        webhookRow(pay("11"));   // queued again
        dispatcher.dispatchBatch(1);
        assertThat(received.poll(5, TimeUnit.SECONDS)).isNotNull();

        // The stored URL is checked again before enabling: one pointing inside stays off.
        jdbc.update("UPDATE webhook_endpoints SET is_active = FALSE, url = ? WHERE id = ?",
                "http://localhost:" + merchantServer.getAddress().getPort() + "/hook", ep.id());
        mvc.perform(post("/api/v1/merchant/webhooks/{id}/enable", ep.id())
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("WEBHOOK_URL_REJECTED"));
        assertThat(endpoints.findById(ep.id()).orElseThrow().isActive()).isFalse();
    }

    @Test
    void aMerchantDemotedToUserGetsNoMoreWebhooksUntilPromotedAgain() throws Exception {
        createEndpoint();
        UUID queuedBefore = webhookRow(pay("10")).getId();
        setRole(merchant.userId(), UserRole.USER);

        // Already queued: dropped at send time, the (ex-)merchant is not called.
        dispatcher.dispatchBatch(1);
        assertThat(received).isEmpty();
        assertThat(outbox.findById(queuedBefore).orElseThrow().getStatus()).isEqualTo(OutboxStatus.FAILED);
        // New payments: nothing queued at all (the endpoint itself is kept).
        assertThat(outbox.findByAggregateId(pay("11"))).extracting(OutboxEvent::getDestination)
                .containsExactly(OutboxDestination.RABBITMQ);

        setRole(merchant.userId(), UserRole.MERCHANT);
        webhookRow(pay("12"));
        dispatcher.dispatchBatch(1);
        assertThat(received.poll(5, TimeUnit.SECONDS)).isNotNull();
    }

    /** Task 20, F4: 10 creates at once for a merchant limited to 5: exactly 5 endpoints exist. */
    @Test
    void parallelEndpointCreatesNeverExceedTheQuota() throws Exception {
        java.net.URI uri = java.net.URI.create(hookUrl);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(10);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<String> outcomes = new java.util.ArrayList<>();
        try {
            List<java.util.concurrent.Future<String>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 10; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        webhookService.create(merchant.userId(), uri, key());
                        return "CREATED";
                    } catch (com.mockwallet.infrastructure.exception.BusinessException e) {
                        return e.getErrorCode().name();
                    }
                }));
            }
            start.countDown();
            for (java.util.concurrent.Future<String> f : futures) {
                outcomes.add(f.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(outcomes).filteredOn("CREATED"::equals).hasSize(5);
        assertThat(outcomes).filteredOn("WEBHOOK_LIMIT_REACHED"::equals).hasSize(5);
        assertThat(endpoints.countByUserId(merchant.userId())).isEqualTo(5);
    }

    @Test
    void deletingAnEndpointDropsItsPendingDeliveries() throws Exception {
        Created ep = createEndpoint();
        UUID rowId = webhookRow(pay("10")).getId();

        mvc.perform(delete("/api/v1/merchant/webhooks/{id}", ep.id())
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.droppedDeliveries").value(1));

        assertThat(endpoints.findById(ep.id())).isEmpty();
        assertThat(outbox.findById(rowId)).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    record Created(UUID id, String secret) {
    }

    private JsonNode rotate(UUID endpointId, int graceHours) throws Exception {
        return json(mvc.perform(post("/api/v1/merchant/webhooks/{id}/rotate-secret", endpointId)
                        .param("graceHours", Integer.toString(graceHours))
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", key()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private void setRole(UUID userId, UserRole role) {
        new TransactionTemplate(txManager).executeWithoutResult(s -> users.findById(userId).orElseThrow().setRole(role));
    }

    private Created createEndpoint() throws Exception {
        JsonNode body = json(mvc.perform(post("/api/v1/merchant/webhooks")
                        .header("Authorization", merchantBearer).header("X-Idempotency-Key", key())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"" + hookUrl + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        return new Created(UUID.fromString(body.at("/data/endpoint/id").asText()), body.at("/data/secret").asText());
    }

    /** Customer pays the merchant (P2P transfer). */
    private UUID pay(String amount) {
        return transferService.transferMoney(new TransferCommand(customer.userId(), merchant.phone(),
                new java.math.BigDecimal(amount), null, "order", key())).response().transactionId();
    }

    private OutboxEvent webhookRow(UUID transactionId) {
        List<OutboxEvent> rows = outbox.findByAggregateId(transactionId).stream()
                .filter(e -> e.getDestination() == OutboxDestination.WEBHOOK).toList();
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private JsonNode json(String s) throws IOException {
        return objectMapper.readTree(s);
    }

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}

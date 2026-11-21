package com.mockwallet.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.otp.OtpSender;
import com.mockwallet.webhook.MerchantSignatureVerifier;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End to end over REAL HTTP (random port) on REAL infrastructure started for this class only:
 * PostgreSQL 16, Redis 7 and RabbitMQ 4 (Testcontainers; skipped without Docker). Flyway builds the
 * schema from V1..V5 on an empty database, so the final reconciliation covers every row there is.
 * <p>
 * Background jobs are ON (outbox relay, webhook dispatcher, scheduler, RabbitMQ listener): the
 * test only waits for their effects. Only two things outside the wallet are replaced: the SMS
 * gateway (an OtpSender that keeps the code) and the merchant (a JDK HTTP server on 127.0.0.1).
 * One flow, one method: every step needs the state of the previous ones.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.outbox.relay.enabled=true",
        "app.outbox.relay.fixed-delay=PT0.3S",
        "app.webhook.dispatcher.enabled=true",
        "app.webhook.dispatcher.fixed-delay=PT0.3S",
        "app.schedule.enabled=true",
        "app.schedule.fixed-delay=PT1S",
        "spring.rabbitmq.listener.simple.auto-startup=true"})
@ActiveProfiles("test")   // http + 127.0.0.1 allowed for the merchant server; datasource/redis/rabbit overridden below
@Import(WalletEndToEndTest.SmsGateway.class)
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfEnvironmentVariable(named = "JWT_SECRET", matches = ".+")
@DirtiesContext   // stops the background jobs and listeners with this class
class WalletEndToEndTest {

    // Throwaway credentials, generated per run: nothing secret is stored in the code.
    private static final String DB_PASSWORD = UUID.randomUUID().toString();
    private static final String ADMIN_PHONE = "0399" + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    private static final String ADMIN_PASSWORD = "Adm1n-" + UUID.randomUUID();
    private static final String PASSWORD = "Secret-" + UUID.randomUUID().toString().substring(0, 8) + "1";
    private static final String PIN = "482915";

    @Container
    static final GenericContainer<?> POSTGRES = new GenericContainer<>(DockerImageName.parse("postgres:16-alpine"))
            .withEnv("POSTGRES_DB", "wallet_e2e")
            .withEnv("POSTGRES_USER", "wallet")
            .withEnv("POSTGRES_PASSWORD", DB_PASSWORD)
            .withExposedPorts(5432)
            // initdb restarts the server once: wait for the SECOND "ready" line
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2))
            .withStartupTimeout(Duration.ofSeconds(60));

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));

    @Container
    static final RabbitMQContainer RABBIT =
            new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.3.7-management-alpine"));

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://%s:%d/wallet_e2e"
                .formatted(POSTGRES.getHost(), POSTGRES.getMappedPort(5432)));
        r.add("spring.datasource.username", () -> "wallet");
        r.add("spring.datasource.password", () -> DB_PASSWORD);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        r.add("spring.data.redis.password", () -> "");
        r.add("spring.rabbitmq.host", RABBIT::getHost);
        r.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        r.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        r.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        r.add("spring.rabbitmq.virtual-host", () -> "/");
        // The first ADMIN is created by the real bootstrap path (BCrypt hash given, as in .env).
        r.add("app.admin.bootstrap.phone", () -> ADMIN_PHONE);
        r.add("app.admin.bootstrap.password-hash", () -> new BCryptPasswordEncoder(10).encode(ADMIN_PASSWORD));
    }

    /** Stands in for the SMS provider: the API never returns the code. */
    @TestConfiguration
    static class SmsGateway {
        static final Map<String, String> LAST_CODE = new ConcurrentHashMap<>();

        @Bean
        @Primary
        OtpSender smsGateway() {
            return (phone, code, purpose, ttl) -> LAST_CODE.put(phone, code);
        }
    }

    record Received(String eventId, String timestamp, String signature, byte[] body) {
    }

    record Resp(int status, JsonNode json, HttpResponse<String> raw) {
        /** Fails with the response body in the message, so a wrong status explains itself. */
        Resp expect(int expected) {
            assertThat(status).as("%s %s -> %s", raw.request().method(), raw.request().uri().getPath(), json).isEqualTo(expected);
            return this;
        }

        JsonNode data() {
            return json.path("data");
        }

        String header(String name) {
            return raw.headers().firstValue(name).orElse(null);
        }
    }

    static HttpServer merchant;
    static final BlockingQueue<Received> webhooks = new LinkedBlockingQueue<>();

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;   // only to OBSERVE state (and once to move a schedule's clock)
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startMerchant() throws IOException {
        merchant = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        merchant.createContext("/hook", exchange -> {
            webhooks.add(new Received(exchange.getRequestHeaders().getFirst("X-Event-Id"),
                    exchange.getRequestHeaders().getFirst("X-Timestamp"),
                    exchange.getRequestHeaders().getFirst("X-Signature"),
                    exchange.getRequestBody().readAllBytes()));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        merchant.start();
    }

    @AfterAll
    static void stopMerchant() {
        merchant.stop(0);
    }

    @Test
    void fullWalletLifecycleOverHttp() throws Exception {
        // ---------------------------------------------------------------- 1. register, log in, PIN
        String alicePhone = phone();
        String shopPhone = phone();
        String aliceId = post("/api/v1/auth/register", null, null,
                Map.of("phone", alicePhone, "password", PASSWORD, "fullName", "Alice E2E")).expect(201).data().path("userId").asText();
        String shopId = post("/api/v1/auth/register", null, null,
                Map.of("phone", shopPhone, "password", PASSWORD, "fullName", "Shop E2E")).expect(201).data().path("userId").asText();
        String alice = login(alicePhone, PASSWORD);
        post("/api/v1/auth/pin", alice, null, Map.of("newPin", PIN)).expect(200);
        // Unauthenticated calls are rejected by the security chain (JSON 401, not a redirect).
        assertThat(get("/api/v1/wallet", null).status()).isEqualTo(401);

        // ---------------------------------------------------------------- 2. cash-in (idempotent)
        String cashKey = key();
        post("/api/v1/wallet/cash-in", alice, cashKey, Map.of("amount", "50000000")).expect(201);
        Resp replay = post("/api/v1/wallet/cash-in", alice, cashKey, Map.of("amount", "50000000")).expect(201);
        assertThat(replay.header("X-Idempotency-Replayed")).isEqualTo("true");
        assertThat(balance(alice)).isEqualByComparingTo("50000000");   // credited once

        // ---------------------------------------------------------------- 3. admin makes the shop a merchant, webhook registered
        String admin = login(ADMIN_PHONE, ADMIN_PASSWORD);
        post("/api/v1/admin/users/" + shopId + "/role", admin, key(), Map.of("role", "MERCHANT", "reason", "e2e onboarding")).expect(200);
        String shop = login(shopPhone, PASSWORD);   // new token carries MERCHANT
        Resp hook = post("/api/v1/merchant/webhooks", shop, key(),
                Map.of("url", "http://127.0.0.1:" + merchant.getAddress().getPort() + "/hook")).expect(201);
        String webhookSecret = hook.data().path("secret").asText();
        assertThat(webhookSecret).startsWith("whsec_");

        // ---------------------------------------------------------------- 4. transfer with fee (+ OTP above 5M)
        BigDecimal amount = new BigDecimal("12000000");
        Resp quote = get("/api/v1/fees/quote?type=TRANSFER&amount=12000000", alice).expect(200);
        assertThat(new BigDecimal(quote.data().path("fee").asText())).isEqualByComparingTo("12000");   // 0.1%, V3 rule
        String transferKey = key();
        Map<String, Object> transfer = Map.of("receiverPhone", shopPhone, "amount", "12000000", "pin", PIN, "expectedFee", "12000");
        assertThat(post("/api/v1/transfers", alice, transferKey, transfer).expect(403).json().path("code").asText())
                .isEqualTo("OTP_REQUIRED");
        post("/api/v1/otp/request", alice, null,
                Map.of("purpose", "TRANSFER", "receiverPhone", shopPhone, "amount", "12000000")).expect(200);
        String otp = SmsGateway.LAST_CODE.get(alicePhone);
        Map<String, Object> withOtp = new java.util.HashMap<>(transfer);
        withOtp.put("otp", otp);
        Resp paid = post("/api/v1/transfers", alice, transferKey, withOtp).expect(201);
        String transferId = paid.data().path("transactionId").asText();
        assertThat(new BigDecimal(paid.data().path("feeAmount").asText())).isEqualByComparingTo("12000");
        assertThat(new BigDecimal(paid.data().path("senderBalanceAfter").asText())).isEqualByComparingTo("37988000");
        // Network retry of the SAME request: replayed, never charged twice.
        assertThat(post("/api/v1/transfers", alice, transferKey, withOtp).expect(201).header("X-Idempotency-Replayed")).isEqualTo("true");
        assertThat(balance(alice)).isEqualByComparingTo("37988000");
        assertThat(balance(shop)).isEqualByComparingTo(amount);

        // ---------------------------------------------------------------- 5. history (cursor API + filters)
        JsonNode history = get("/api/v1/wallet/transactions?limit=10", alice).expect(200).data();
        assertThat(history.path("items")).hasSize(2);
        JsonNode newest = history.path("items").get(0);
        assertThat(newest.path("type").asText()).isEqualTo("TRANSFER");
        assertThat(newest.path("direction").asText()).isEqualTo("OUT");
        assertThat(new BigDecimal(newest.path("amount").asText())).isEqualByComparingTo("12012000");   // amount + fee
        assertThat(newest.path("counterparty").asText()).isEqualTo(masked(shopPhone));
        assertThat(get("/api/v1/wallet/transactions?type=CASH_IN", alice).expect(200).data().path("items")).hasSize(1);
        assertThat(get("/api/v1/wallet/transactions?limit=10", shop).expect(200).data().path("items").get(0).path("direction").asText())
                .isEqualTo("IN");

        // ---------------------------------------------------------------- 6. outbox -> RabbitMQ -> consumer, and the signed webhook
        String rabbitEventId = jdbc.queryForObject(
                "SELECT id::text FROM outbox_events WHERE aggregate_id = ?::uuid AND destination = 'RABBITMQ'", String.class, transferId);
        await("outbox row published to RabbitMQ", () -> "PUBLISHED".equals(jdbc.queryForObject(
                "SELECT status FROM outbox_events WHERE id = ?::uuid", String.class, rabbitEventId)));
        await("notification consumer processed the event", () -> jdbc.queryForObject(
                "SELECT count(*) FROM processed_events WHERE consumer = 'notification' AND event_id = ?::uuid", Integer.class, rabbitEventId) == 1);

        Received delivery = webhooks.poll(30, TimeUnit.SECONDS);
        assertThat(delivery).as("webhook delivered to the merchant").isNotNull();
        assertThat(MerchantSignatureVerifier.verify(webhookSecret, delivery.timestamp(), delivery.signature(),
                delivery.body(), Instant.now())).isTrue();
        JsonNode event = json.readTree(delivery.body());
        assertThat(event.at("/data/transactionId").asText()).isEqualTo(transferId);
        assertThat(event.at("/data/direction").asText()).isEqualTo("IN");
        assertThat(new String(delivery.body(), StandardCharsets.UTF_8)).doesNotContain(aliceId, alicePhone);   // merchant's view only
        await("webhook outbox row marked delivered", () -> "PUBLISHED".equals(jdbc.queryForObject(
                "SELECT status FROM outbox_events WHERE id = ?::uuid", String.class, delivery.eventId())));

        // ---------------------------------------------------------------- 7. limits block exactly where they should
        post("/api/v1/admin/limit-rules", admin, key(), Map.of("userId", aliceId, "transactionType", "TRANSFER",
                "limitType", "PER_TRANSACTION", "maxAmount", "1000000")).expect(201);
        Resp blocked = post("/api/v1/transfers", alice, key(), Map.of("receiverPhone", shopPhone, "amount", "2000000", "pin", PIN))
                .expect(422);
        assertThat(blocked.json().path("code").asText()).isEqualTo("LIMIT_EXCEEDED");
        post("/api/v1/transfers", alice, key(), Map.of("receiverPhone", shopPhone, "amount", "1000000", "pin", PIN)).expect(201);
        assertThat(balance(alice)).isEqualByComparingTo("36988000");   // the blocked one moved nothing (1M is free)

        // ---------------------------------------------------------------- 8. reversal (fee refunded too)
        Resp reversed = post("/api/v1/admin/transactions/" + transferId + "/reverse", admin, key(), Map.of("reason", "e2e dispute"))
                .expect(201);
        assertThat(reversed.data().path("originalStatus").asText()).isEqualTo("REVERSED");
        assertThat(balance(alice)).isEqualByComparingTo("49000000");   // 36,988,000 + 12,000,000 + 12,000 fee
        assertThat(balance(shop)).isEqualByComparingTo("1000000");
        assertThat(post("/api/v1/admin/transactions/" + transferId + "/reverse", admin, key(), Map.of("reason", "again"))
                .expect(409).json().path("code").asText()).isEqualTo("TRANSACTION_ALREADY_REVERSED");
        assertThat(get("/api/v1/admin/audit-log?targetId=" + transferId, admin).expect(200).data().path("items").get(0)
                .path("action").asText()).isEqualTo("TRANSACTION_REVERSE");

        // ---------------------------------------------------------------- 9. a scheduled transfer runs by itself
        String runAt = Instant.now().plus(2, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS).toString();
        String scheduleId = post("/api/v1/scheduled-transfers", alice, key(), Map.of("receiverPhone", shopPhone,
                "amount", "100000", "scheduleType", "ONCE", "runAt", runAt, "pin", PIN, "description", "e2e rent"))
                .expect(201).data().path("id").asText();
        // Instead of waiting 2 minutes: the time comes (whole seconds, as the scheduler compares exactly).
        jdbc.update("UPDATE scheduled_transfers SET next_run_at = date_trunc('second', now()) - interval '5 seconds' WHERE id = ?::uuid",
                scheduleId);
        await("scheduler ran the transfer", () -> "COMPLETED".equals(
                get("/api/v1/scheduled-transfers/" + scheduleId, alice).data().path("status").asText()));
        assertThat(balance(alice)).isEqualByComparingTo("48900000");
        assertThat(balance(shop)).isEqualByComparingTo("1100000");

        // ---------------------------------------------------------------- 10. the books are clean
        JsonNode recon = get("/api/v1/admin/reconciliation", admin).expect(200).data();
        assertThat(recon.path("issues")).as(recon.toString()).isEmpty();
        assertThat(recon.path("ok").asBoolean()).isTrue();
        assertThat(recon.path("transactionsChecked").asLong()).isEqualTo(5);   // cash-in, 2 transfers, reversal, scheduled
        // Every wallet together (users + SYSTEM_CASH + SYSTEM_FEE) sums to zero.
        assertThat(jdbc.queryForObject("SELECT SUM(balance) FROM wallets", BigDecimal.class)).isEqualByComparingTo("0");
    }

    // ------------------------------------------------------------------ helpers

    private Resp post(String path, String token, String idempotencyKey, Object body) throws Exception {
        HttpRequest.Builder b = request(path, token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (idempotencyKey != null) {
            b.header("X-Idempotency-Key", idempotencyKey);
        }
        return send(b.build());
    }

    private Resp get(String path, String token) {
        try {
            return send(request(path, token).GET().build());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequest.Builder request(String path, String token) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20)).header("Accept", "application/json");
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return b;
    }

    private Resp send(HttpRequest request) throws Exception {
        HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString());
        JsonNode body = r.body() == null || r.body().isBlank() ? json.createObjectNode() : json.readTree(r.body());
        return new Resp(r.statusCode(), body, r);
    }

    private String login(String phone, String password) throws Exception {
        return post("/api/v1/auth/login", null, null, Map.of("phone", phone, "password", password))
                .expect(200).data().path("accessToken").asText();
    }

    private BigDecimal balance(String token) {
        return new BigDecimal(get("/api/v1/wallet", token).expect(200).data().path("balance").asText());
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("Timed out waiting for: " + what);
    }

    private static String phone() {
        return "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    private static String masked(String phone) {
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}

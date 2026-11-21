package com.mockwallet.otp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.otp.OtpPurpose;
import com.mockwallet.auth.otp.OtpSender;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.TransferFacade;
import com.mockwallet.wallet.repository.WalletRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;
import com.mockwallet.infrastructure.exception.ErrorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * OTP + QR end to end: real Redis (db 1, flushed), real PostgreSQL (commits: the facade must run
 * outside a transaction). Thresholds 100 VND (transfer and cash-out) and TTL 3 s so expiry is testable.
 */
@SpringBootTest(properties = {
        "app.otp.transfer-threshold=100",
        "app.otp.cash-out-threshold=100",
        "app.otp.ttl=3s",
        "app.otp.max-failures=5",
        "app.otp.lock=1m",
        "app.otp.max-requests=3",
        "app.otp.request-window=1m"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(OtpAndQrTest.CapturingSender.class)
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class OtpAndQrTest {

    static final String PIN = "482915";

    /** Stands in for the SMS: the API never returns the code and Redis only holds its HMAC. */
    @TestConfiguration
    static class CapturingSender {
        static final Map<String, String> LAST_CODE = new ConcurrentHashMap<>();
        static final Map<String, java.util.concurrent.atomic.AtomicInteger> SENT = new ConcurrentHashMap<>();

        @Bean
        @Primary
        OtpSender capturingOtpSender() {
            return (phone, code, purpose, ttl) -> {
                LAST_CODE.put(phone, code);
                SENT.computeIfAbsent(phone, p -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired StringRedisTemplate redis;
    @Autowired RegistrationService registrationService;
    @Autowired PinService pinService;
    @Autowired CashService cashService;
    @Autowired TransferFacade transferFacade;
    @Autowired com.mockwallet.auth.otp.OtpVerifier otpVerifier;
    @Autowired com.mockwallet.auth.otp.OtpService otpService;
    @Autowired WalletRepository wallets;
    @Autowired JwtService jwt;

    RegisterResponse alice, bob;
    String bearer;

    @BeforeEach
    void setUp() {
        Objects.requireNonNull(redis.getConnectionFactory()).getConnection().serverCommands().flushDb();
        alice = register("Alice Otp");
        bob = register("Bob Otp");
        pinService.setPin(alice.userId(), null, PIN);
        cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("10000"), null, "seed", key()));
        bearer = "Bearer " + jwt.issue(alice.userId(), "USER").token();
    }

    // ------------------------------------------------------------------ OTP

    @Test
    void belowThresholdNoOtpIsNeeded() throws Exception {
        transfer(key(), "100", PIN, null).andExpect(status().isCreated()); // = threshold, not above
    }

    @Test
    void aboveThresholdWithoutOtpIs403OtpRequired() throws Exception {
        transfer(key(), "150", PIN, null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_REQUIRED"));
    }

    @Test
    void otpWorksExactlyOnceButAnIdempotentRetryStillReplays() throws Exception {
        String body = requestOtp(bob.phone(), "150").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSeconds").value(3))
                .andExpect(jsonPath("$.data.sentTo").value(masked(alice.phone())))
                .andReturn().getResponse().getContentAsString();
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        assertThat(code).matches("\\d{6}");
        assertThat(body).doesNotContain(code); // the API never returns the code

        String k1 = key();
        transfer(k1, "150", PIN, code).andExpect(status().isCreated());
        // same code, new request -> refused
        transfer(key(), "150", PIN, code).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_ALREADY_USED"));
        // the SAME request retried (network failure) -> replayed, not refused
        transfer(k1, "150", PIN, code).andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotency-Replayed", "true"));
        assertThat(balance(bob)).isEqualByComparingTo("150");
    }

    @Test
    void otpIsBoundToReceiverAndAmount() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        transfer(key(), "151", PIN, code).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OTP_INVALID"));
        assertThat(balance(bob)).isEqualByComparingTo("0");
    }

    @Test
    void expiredOtpIsRefused() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        Thread.sleep(3_300);
        transfer(key(), "150", PIN, code).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
    }

    @Test
    void fiveWrongCodesLockOtpChecksEvenForTheRightCodeAndNewRequests() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        String wrong = code.equals("000001") ? "000002" : "000001";
        for (int i = 0; i < 5; i++) {
            transfer(key(), "150", PIN, wrong).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OTP_INVALID"));
        }
        transfer(key(), "150", PIN, code).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        requestOtp(bob.phone(), "150").andExpect(status().isTooManyRequests()); // cannot reset the lock by asking again
        assertThat(redis.hasKey("otp:TRANSFER:" + alice.userId())).isFalse(); // pending code discarded
        assertThat(balance(bob)).isEqualByComparingTo("0");
    }

    @Test
    void wrongPinDoesNotBurnTheOtp() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        transfer(key(), "150", "730264", code).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("INVALID_PIN"));
        transfer(key(), "150", PIN, code).andExpect(status().isCreated());
    }

    @Test
    void redisHoldsOnlyAnHmacOfTheCode() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        String stored = redis.opsForValue().get("otp:TRANSFER:" + alice.userId());
        assertThat(stored).hasSize(43).doesNotContain(code);
        assertThat(redis.getExpire("otp:TRANSFER:" + alice.userId())).isBetween(1L, 3L);
    }

    @Test
    void otpRequestsAreRateLimited() throws Exception {
        for (int i = 0; i < 3; i++) requestOtp(bob.phone(), "150").andExpect(status().isOk());
        requestOtp(bob.phone(), "150").andExpect(status().isTooManyRequests());
    }

    /**
     * Review F01: the OTP is consumed BEFORE the money transaction, which then rolls back (FEE_CHANGED),
     * so the idempotency claim is gone. The same key must not carry OTHER content past the OTP step on
     * the strength of the consumed code; the same content retried must still go through.
     */
    @Test
    void consumedOtpDoesNotAuthorizeOtherContentAfterARollback() throws Exception {
        RegisterResponse carol = register("Carol Otp");
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        String k = key();

        transferTo(k, bob.phone(), "150", code, "5").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FEE_CHANGED"));          // code consumed, money tx rolled back

        transferTo(k, carol.phone(), "150", "000000", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_ALREADY_USED"));     // other receiver
        transferTo(k, bob.phone(), "151", "000000", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_ALREADY_USED"));     // other amount
        assertThat(balance(carol)).isEqualByComparingTo("0");
        assertThat(balance(bob)).isEqualByComparingTo("0");

        transferTo(k, bob.phone(), "150", code, null).andExpect(status().isCreated()); // same content: retry works
        assertThat(balance(bob)).isEqualByComparingTo("150");
    }

    /** A code asked for ONE transfer cannot create a standing order; a SCHEDULE code can. */
    @Test
    void scheduleNeedsItsOwnOtpPurpose() throws Exception {
        String runAt = java.time.Instant.now().plus(2, java.time.temporal.ChronoUnit.DAYS)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
        requestOtp("TRANSFER", bob.phone(), "150").andExpect(status().isOk());
        String transferCode = CapturingSender.LAST_CODE.get(alice.phone());
        createSchedule(key(), runAt, transferCode).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));            // no pending SCHEDULE code at all
        transfer(key(), "150", PIN, transferCode).andExpect(status().isCreated()); // still fine for its own purpose

        requestOtp("SCHEDULE", bob.phone(), "150").andExpect(status().isOk());
        String created = createSchedule(key(), runAt, CapturingSender.LAST_CODE.get(alice.phone()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(created, "$.data.id");
        mvc.perform(post("/api/v1/scheduled-transfers/" + id + "/cancel").header("Authorization", bearer)
                .header("X-Idempotency-Key", key())).andExpect(status().isOk());
    }

    /** Review F02: 10 parallel OTP requests; only max-requests (3) are issued and sent, the rest get 429. */
    @Test
    void parallelOtpRequestsDoNotExceedTheQuota() throws Exception {
        String context = com.mockwallet.auth.otp.OtpVerifier.transferContext(bob.phone(), new BigDecimal("150"));
        CapturingSender.SENT.remove(alice.phone());
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch go = new CountDownLatch(1);
        List<ErrorCode> refused = new ArrayList<>();
        int issued = 0;
        try {
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return otpService.request(alice.userId(), com.mockwallet.auth.otp.OtpPurpose.TRANSFER, context);
                }));
            }
            go.countDown();
            for (Future<?> f : fs) {
                try { f.get(30, TimeUnit.SECONDS); issued++; }
                catch (ExecutionException e) { refused.add(((BusinessException) e.getCause()).getErrorCode()); }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(issued).isEqualTo(3);
        assertThat(refused).hasSize(7).containsOnly(ErrorCode.TOO_MANY_ATTEMPTS);
        assertThat(CapturingSender.SENT.get(alice.phone())).hasValue(3);
    }

    /** Two different requests race with the same code: exactly one wins (atomic compare-and-set). */
    @Test
    void concurrentUseOfOneCodeSucceedsOnce() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return transferFacade.transfer(new TransferCommand(alice.userId(), bob.phone(),
                            new BigDecimal("150"), null, "race", key()), PIN, code);
                }));
            }
            go.countDown();
            int ok = 0;
            for (Future<?> f : fs) {
                try { f.get(30, TimeUnit.SECONDS); ok++; }
                catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(BusinessException.class)
                            .extracting("errorCode").hasToString("OTP_ALREADY_USED");
                }
            }
            assertThat(ok).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(balance(bob)).isEqualByComparingTo("150");
    }

    /**
     * Task 20, F2: 20 wrong codes at the same time. Each guess is counted BEFORE the comparison, so
     * at most 5 are compared (OTP_INVALID); the rest are refused (TOO_MANY_ATTEMPTS) or find the code
     * already discarded after the 5th failure (OTP_EXPIRED). The real code is unusable afterwards.
     */
    @Test
    void parallelWrongOtpGuessesAreComparedAtMostFiveTimes() throws Exception {
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        String wrong = code.equals("000000") ? "000001" : "000000";
        String context = com.mockwallet.auth.otp.OtpVerifier.transferContext(bob.phone(), new BigDecimal("150"));

        java.util.List<ErrorCode> codes = new java.util.ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch start = new CountDownLatch(1);
        try {
            java.util.List<Future<ErrorCode>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        otpVerifier.verifyAndConsume(alice.userId(), com.mockwallet.auth.otp.OtpPurpose.TRANSFER, context, wrong, key());
                        return null;
                    } catch (com.mockwallet.infrastructure.exception.BusinessException e) {
                        return e.getErrorCode();
                    }
                }));
            }
            start.countDown();
            for (Future<ErrorCode> f : futures) {
                codes.add(f.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(codes).filteredOn(ErrorCode.OTP_INVALID::equals).hasSize(5);
        assertThat(codes).doesNotContainNull()
                .allMatch(c -> c == ErrorCode.OTP_INVALID || c == ErrorCode.TOO_MANY_ATTEMPTS || c == ErrorCode.OTP_EXPIRED);
        transfer(key(), "150", PIN, code).andExpect(status().is4xxClientError());   // the real code is gone too
    }

    // ------------------------------------------------------------------ OTP for large withdrawals

    @Test
    void largeCashOutNeedsAnOtpBoundToItsAmountAndPurpose() throws Exception {
        cashOut(key(), "100", null).andExpect(status().isCreated());   // = threshold: PIN only
        cashOut(key(), "150", null).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OTP_REQUIRED"));

        // A TRANSFER code never works for a withdrawal (purpose is part of the key and of the MAC).
        requestOtp(bob.phone(), "150").andExpect(status().isOk());
        String transferCode = CapturingSender.LAST_CODE.get(alice.phone());
        cashOut(key(), "150", transferCode).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OTP_EXPIRED"));

        mvc.perform(post("/api/v1/otp/request").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"purpose\":\"CASH_OUT\",\"amount\":150}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.purpose").value("CASH_OUT"));
        String code = CapturingSender.LAST_CODE.get(alice.phone());
        cashOut(key(), "151", code).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("OTP_INVALID"));

        BigDecimal before = balance(alice);
        String k = key();
        cashOut(k, "150", code).andExpect(status().isCreated());
        cashOut(k, "150", code).andExpect(status().isCreated()).andExpect(header().string("X-Idempotency-Replayed", "true"));
        assertThat(balance(alice)).isEqualByComparingTo(before.subtract(new BigDecimal("150")));
    }

    // ------------------------------------------------------------------ expected fee

    @Test
    void expectedFeeDifferentFromTheActualFeeIs409AndNothingMoves() throws Exception {
        BigDecimal before = balance(alice);
        String k = key();
        transferWithFee(k, "100", "5").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FEE_CHANGED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("0.0000")));
        assertThat(balance(alice)).isEqualByComparingTo(before);
        // Same key again with the fee now shown: the first attempt rolled back, so it is processed.
        transferWithFee(k, "100", "0.0000").andExpect(status().isCreated()).andExpect(jsonPath("$.data.feeAmount").value("0.0000"));
        assertThat(balance(alice)).isEqualByComparingTo(before.subtract(new BigDecimal("100")));
    }

    // ------------------------------------------------------------------ QR

    @Test
    void qrRoundTripAndTamperingIsDetected() throws Exception {
        String payload = json.readTree(mvc.perform(get("/api/v1/wallet/qr").header("Authorization", bearer)
                        .param("amount", "150.5").param("note", "Cà phê & bánh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.amount").value("150.5000"))
                .andReturn().getResponse().getContentAsString()).at("/data/payload").asText();
        assertThat(payload).startsWith("mockwallet:pay?v=1&to=" + alice.phone()).contains("&sig=");

        verifyQr(payload).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.receiverPhone").value(alice.phone()))
                .andExpect(jsonPath("$.data.receiverPhoneMasked").value(masked(alice.phone())))
                .andExpect(jsonPath("$.data.amount").value("150.5000"))
                .andExpect(jsonPath("$.data.note").value("Cà phê & bánh"))
                .andExpect(jsonPath("$.data.receiverActive").value(true))
                .andExpect(jsonPath("$.data.expiresAt").exists());   // dynamic QR: signed expiry

        for (String forged : List.of(
                payload.replace("amount=150.5000", "amount=1.0000"),       // changed amount
                payload.replace("to=" + alice.phone(), "to=" + bob.phone()), // changed receiver
                payload.replaceAll("&sig=[^&]*", ""),                        // signature removed
                payload + "&amount=9.0000",                                  // duplicated field
                payload.replaceAll("&exp=\\d+", "&exp=9999999999"),             // expiry pushed back
                payload.replaceAll("&exp=\\d+", ""),                             // expiry removed
                "http://evil.example/pay?to=" + bob.phone())) {
            verifyQr(forged).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("QR_INVALID"));
        }
    }

    @Test
    void staticQrHasNoAmountAndTransfersNeverTrustTheQr() throws Exception {
        String payload = json.readTree(mvc.perform(get("/api/v1/wallet/qr")
                        .header("Authorization", "Bearer " + jwt.issue(bob.userId(), "USER").token()))
                .andReturn().getResponse().getContentAsString()).at("/data/payload").asText();
        verifyQr(payload).andExpect(jsonPath("$.data.amount").doesNotExist());
        // whatever a QR says, the transfer uses only what is posted (and validates it)
        transfer(key(), "20", PIN, null).andExpect(status().isCreated());
        assertThat(balance(bob)).isEqualByComparingTo("20");
    }

    @Test
    void weakQrKeyFailsFast() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        new com.mockwallet.transaction.service.PaymentQrService(null, "c2hvcnQ=",
                                java.time.Duration.ofMinutes(15), java.time.Clock.systemUTC()))
                .hasMessageContaining("at least 256 bits");
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions requestOtp(String receiverPhone, String amount) throws Exception {
        return requestOtp("TRANSFER", receiverPhone, amount);
    }

    private ResultActions requestOtp(String purpose, String receiverPhone, String amount) throws Exception {
        return mvc.perform(post("/api/v1/otp/request").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"purpose\":\"%s\",\"receiverPhone\":\"%s\",\"amount\":%s}".formatted(purpose, receiverPhone, amount)));
    }

    private ResultActions createSchedule(String key, String runAt, String otp) throws Exception {
        return mvc.perform(post("/api/v1/scheduled-transfers").header("Authorization", bearer).header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"receiverPhone":"%s","amount":"150","scheduleType":"ONCE","runAt":"%s","pin":"%s","otp":"%s"}
                        """.formatted(bob.phone(), runAt, PIN, otp)));
    }

    private ResultActions transfer(String key, String amount, String pin, String otp) throws Exception {
        String otpField = otp == null ? "" : ",\"otp\":\"" + otp + "\"";
        return mvc.perform(post("/api/v1/transfers").header("Authorization", bearer).header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"receiverPhone\":\"%s\",\"amount\":%s,\"pin\":\"%s\"%s}".formatted(bob.phone(), amount, pin, otpField)));
    }

    private ResultActions transferTo(String key, String phone, String amount, String otp, String expectedFee) throws Exception {
        String extra = (otp == null ? "" : ",\"otp\":\"" + otp + "\"")
                + (expectedFee == null ? "" : ",\"expectedFee\":\"" + expectedFee + "\"");
        return mvc.perform(post("/api/v1/transfers").header("Authorization", bearer).header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"receiverPhone\":\"%s\",\"amount\":%s,\"pin\":\"%s\"%s}".formatted(phone, amount, PIN, extra)));
    }

    private ResultActions transferWithFee(String key, String amount, String expectedFee) throws Exception {
        return mvc.perform(post("/api/v1/transfers").header("Authorization", bearer).header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"receiverPhone\":\"%s\",\"amount\":%s,\"pin\":\"%s\",\"expectedFee\":\"%s\"}"
                        .formatted(bob.phone(), amount, PIN, expectedFee)));
    }

    private ResultActions cashOut(String key, String amount, String otp) throws Exception {
        String otpField = otp == null ? "" : ",\"otp\":\"" + otp + "\"";
        return mvc.perform(post("/api/v1/wallet/cash-out").header("Authorization", bearer).header("X-Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":%s,\"pin\":\"%s\"%s}".formatted(amount, PIN, otpField)));
    }

    private ResultActions verifyQr(String payload) throws Exception {
        return mvc.perform(post("/api/v1/wallet/qr/verify").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("payload", payload))));
    }

    private RegisterResponse register(String name) {
        String phone = "07" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private BigDecimal balance(RegisterResponse u) {
        return wallets.findById(u.walletId()).orElseThrow().getBalance();
    }

    private static String masked(String phone) {
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}

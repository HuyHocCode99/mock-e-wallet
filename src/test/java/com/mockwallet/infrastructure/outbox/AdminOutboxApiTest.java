package com.mockwallet.infrastructure.outbox;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.notification.NotificationSender;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.service.CashService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class AdminOutboxApiTest {

    @Autowired MockMvc mvc;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired CashService cashService;
    @Autowired OutboxEventRepository outbox;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    @MockBean OutboxPublisher publisher;          // same mocks as OutboxTest = one shared context
    @MockBean NotificationSender notificationSender;

    RegisterResponse admin;
    RegisterResponse user;
    String adminBearer;

    @BeforeEach
    void setUp() {
        admin = register("Admin");
        user = register("User");
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                users.findById(admin.userId()).orElseThrow().setRole(UserRole.ADMIN));
        adminBearer = "Bearer " + jwtService.issue(admin.userId(), "ADMIN").token();
    }

    @Test
    void failedEventIsListedThenRequeuedOnceAndTheRetryReplays() throws Exception {
        UUID id = failedEvent();

        mvc.perform(get("/api/v1/admin/outbox").param("status", "FAILED").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(id.toString())));

        String key = UUID.randomUUID().toString();
        String first = mvc.perform(post("/api/v1/admin/outbox/{id}/requeue", id)
                        .header("Authorization", adminBearer).header("X-Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.attempts").value(0))
                .andReturn().getResponse().getContentAsString();

        OutboxEvent row = outbox.findById(id).orElseThrow();
        assertThat(row.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(row.getLastError()).startsWith("Requeued by admin " + admin.userId())
                .contains("Previous error: broker down");

        // Same key again: the stored answer, nothing done twice.
        mvc.perform(post("/api/v1/admin/outbox/{id}/requeue", id)
                        .header("Authorization", adminBearer).header("X-Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Idempotency-Replayed", "true"))
                .andExpect(content().json(first));
    }

    @Test
    void onlyFailedEventsCanBeRequeued() throws Exception {
        UUID pending = newEvent();   // still PENDING
        mvc.perform(post("/api/v1/admin/outbox/{id}/requeue", pending)
                        .header("Authorization", adminBearer).header("X-Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        mvc.perform(post("/api/v1/admin/outbox/{id}/requeue", UUID.randomUUID())
                        .header("Authorization", adminBearer).header("X-Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void bulkRequeueAndSummary() throws Exception {
        UUID id = failedEvent();

        mvc.perform(get("/api/v1/admin/outbox/summary").header("Authorization", adminBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.FAILED.RABBITMQ").isNumber());

        // At most 1000 rows per call, oldest first. The shared test DB can hold a larger FAILED backlog
        // (it only grows), and this row is the newest: call again until the backlog reaches it.
        int calls = 0;
        int requeued;
        do {
            String body = mvc.perform(post("/api/v1/admin/outbox/requeue-failed")
                            .header("Authorization", adminBearer).header("X-Idempotency-Key", UUID.randomUUID().toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.requeued").isNumber())
                    .andReturn().getResponse().getContentAsString();
            requeued = com.jayway.jsonpath.JsonPath.read(body, "$.data.requeued");
        } while (outbox.findById(id).orElseThrow().getStatus() == OutboxStatus.FAILED && requeued == 1000 && ++calls < 20);
        assertThat(outbox.findById(id).orElseThrow().getStatus()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void nonAdminsAreRefused() throws Exception {
        String userBearer = "Bearer " + jwtService.issue(user.userId(), "USER").token();
        mvc.perform(get("/api/v1/admin/outbox").header("Authorization", userBearer))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/admin/outbox/requeue-failed")
                        .header("Authorization", userBearer).header("X-Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
    }

    private UUID failedEvent() {
        UUID id = newEvent();
        jdbc.update("UPDATE outbox_events SET status = 'FAILED', attempts = 15, last_error = 'broker down' WHERE id = ?", id);
        return id;
    }

    private UUID newEvent() {
        UUID txId = cashService.cashIn(new CashCommand(user.userId(), BigDecimal.TEN, null, null, UUID.randomUUID().toString()))
                .response().transactionId();
        return outbox.findByAggregateId(txId).get(0).getId();
    }

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }
}

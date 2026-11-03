package com.mockwallet.infrastructure.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.notification.NotificationSender;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.transaction.service.ReversalService;
import com.mockwallet.transaction.service.TransferService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * Outbox on the real test database (mock_ewallet_test). The broker is replaced by a mocked
 * OutboxPublisher, so this runs without Docker; OutboxRabbitMqTest covers the real RabbitMQ.
 *
 * The test DB holds PENDING rows written by other test classes (no relay runs in tests). To make
 * the relay pick exactly the row under test, that row is made "due first" (next_attempt_at = epoch)
 * and relayBatch(1) is used.
 */
@SpringBootTest
@AutoConfigureMockMvc   // same context as AdminOutboxApiTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "DB_USER", matches = ".+")
class OutboxTest {

    @Autowired TransferService transferService;
    @Autowired CashService cashService;
    @Autowired ReversalService reversalService;
    @Autowired RegistrationService registrationService;
    @Autowired UserRepository users;
    @Autowired TransactionRepository transactions;
    @Autowired OutboxEventRepository outbox;
    @Autowired OutboxRelay relay;
    @Autowired OutboxCleaner cleaner;
    @Autowired OutboxProperties properties;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    @MockBean OutboxPublisher publisher;
    @MockBean NotificationSender notificationSender;   // same mocks as the listener test = one shared context

    TransactionTemplate tx;
    RegisterResponse alice;
    RegisterResponse bob;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        // Rows left "due first" by an aborted earlier run must not steal relayBatch(1).
        jdbc.update("UPDATE outbox_events SET next_attempt_at = now() WHERE status = 'PENDING' AND next_attempt_at < '2000-01-01'");
        alice = register("Alice");
        bob = register("Bob");
        cashIn(alice, "1000");
    }

    // ------------------------------------------------------------------ writing events

    @Test
    void transferWritesExactlyOneEventWithAMinimalPayload() {
        UUID txId = transferService.transferMoney(new TransferCommand(alice.userId(), bob.phone(),
                new BigDecimal("300"), null, "Tien nha thang 11", key())).response().transactionId();

        OutboxEvent e = single(txId);
        assertThat(e.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(e.getDestination()).isEqualTo(OutboxDestination.RABBITMQ);
        assertThat(e.getAggregateType()).isEqualTo("TRANSACTION");
        assertThat(e.getEventType()).isEqualTo("transaction.completed");
        assertThat(e.getRoutingKey()).isEqualTo("transaction.transfer.completed");
        assertThat(e.getAttempts()).isZero();

        JsonNode p = e.getPayload();
        assertThat(p.get("eventId").asText()).isEqualTo(e.getId().toString());
        JsonNode data = p.get("data");
        assertThat(data.get("transactionId").asText()).isEqualTo(txId.toString());
        assertThat(data.get("amount").asText()).isEqualTo("300.0000");
        assertThat(data.get("recipients")).hasSize(2);
        assertThat(data.get("recipients").get(0).get("userId").asText()).isEqualTo(alice.userId().toString());
        assertThat(data.get("recipients").get(0).get("direction").asText()).isEqualTo("OUT");
        assertThat(data.get("recipients").get(1).get("userId").asText()).isEqualTo(bob.userId().toString());
        assertThat(data.get("recipients").get(1).get("direction").asText()).isEqualTo("IN");

        // Nothing sensitive: no phone numbers, balances or the free-text description.
        String json = p.toString();
        assertThat(json).doesNotContain(alice.phone(), bob.phone(), "Tien nha", "alance");
    }

    @Test
    void replayWithTheSameKeyAddsNoSecondEvent() {
        String key = key();
        CashCommand cmd = new CashCommand(alice.userId(), new BigDecimal("50"), null, "seed", key);
        UUID first = cashService.cashIn(cmd).response().transactionId();
        UUID replayed = cashService.cashIn(cmd).response().transactionId();

        assertThat(replayed).isEqualTo(first);
        assertThat(outbox.findByAggregateId(first)).hasSize(1);
    }

    @Test
    void cashOutAndReversalWriteOneEventEach() {
        UUID cashOutId = cashService.cashOut(new CashCommand(alice.userId(), new BigDecimal("100"), null, null, key()))
                .response().transactionId();
        OutboxEvent cashOut = single(cashOutId);
        assertThat(cashOut.getRoutingKey()).isEqualTo("transaction.cash_out.completed");
        assertThat(cashOut.getPayload().at("/data/recipients")).hasSize(1);   // SYSTEM_CASH is nobody to notify
        assertThat(cashOut.getPayload().at("/data/recipients/0/direction").asText()).isEqualTo("OUT");

        RegisterResponse admin = register("Admin");
        tx.executeWithoutResult(s -> users.findById(admin.userId()).orElseThrow().setRole(UserRole.ADMIN));
        UUID transferId = transfer(alice, bob, "200");
        UUID reversalId = reversalService.reverse(admin.userId(), transferId, "dispute", key())
                .response().reversalTransactionId();

        OutboxEvent reversal = single(reversalId);
        assertThat(reversal.getRoutingKey()).isEqualTo("transaction.reversal.completed");
        JsonNode data = reversal.getPayload().get("data");
        assertThat(data.get("reversalOfId").asText()).isEqualTo(transferId.toString());
        assertThat(data.get("recipients").toString())
                .contains(alice.userId() + "\",\"direction\":\"IN")     // money comes back to Alice
                .contains(bob.userId() + "\",\"direction\":\"OUT")
                .doesNotContain(admin.userId().toString());             // the admin is not notified
    }

    @Test
    void rolledBackTransactionLeavesNoEvent() {
        UUID[] txId = new UUID[1];
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            txId[0] = cashService.cashIn(new CashCommand(alice.userId(), new BigDecimal("70"), null, null, key()))
                    .response().transactionId();
            assertThat(outbox.findByAggregateId(txId[0])).hasSize(1);   // written, not committed yet
            throw new IllegalStateException("simulated failure after the booking (e.g. the commit fails)");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(transactions.findById(txId[0])).isEmpty();
        assertThat(outbox.findByAggregateId(txId[0])).isEmpty();
    }

    // ------------------------------------------------------------------ relay

    @Test
    void relayPublishesAndMarksPublished() {
        UUID id = newEvent();
        dueFirst(id);
        brokerAccepts();

        assertThat(relay.relayBatch(1)).isEqualTo(1);

        OutboxEvent e = reload(id);
        assertThat(e.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(e.getPublishedAt()).isNotNull();
        assertThat(e.getAttempts()).isZero();
    }

    @Test
    void failedPublishIsRetriedWithBackoffThenPublished() {
        UUID id = newEvent();
        dueFirst(id);
        brokerRejects();

        relay.relayBatch(1);

        OutboxEvent failed = reload(id);
        assertThat(failed.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(failed.getAttempts()).isEqualTo(1);
        assertThat(failed.getLastError()).contains("Unroutable");
        // First retry waits base-backoff (2 s) +/- 20%, measured on the DB clock.
        Duration wait = Duration.between(dbNow(), failed.getNextAttemptAt());
        assertThat(wait).isBetween(Duration.ofMillis(1_000), Duration.ofMillis(2_500));

        // Instead of sleeping until it is due, make it due now; the broker works again.
        dueFirst(id);
        brokerAccepts();
        relay.relayBatch(1);

        OutboxEvent published = reload(id);
        assertThat(published.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
        assertThat(published.getAttempts()).isEqualTo(1);
        assertThat(published.getLastError()).isNull();
    }

    @Test
    void lastAllowedAttemptFailingMarksFailed() {
        UUID id = newEvent();
        int max = properties.relay().maxAttempts();
        jdbc.update("UPDATE outbox_events SET attempts = ? WHERE id = ?", max - 1, id);
        dueFirst(id);
        brokerRejects();

        relay.relayBatch(1);

        OutboxEvent e = reload(id);
        assertThat(e.getStatus()).isEqualTo(OutboxStatus.FAILED);
        assertThat(e.getAttempts()).isEqualTo(max);
    }

    @Test
    void stuckProcessingRowIsReleasedAndTheStaleOwnerIsFenced() {
        UUID id = newEvent();
        dueFirst(id);

        // An instance claims the row... and dies before publishing or recording anything.
        List<ClaimedEvent> claimed = tx.execute(s -> outbox.claimBatch("RABBITMQ", 1).stream().map(ClaimedEvent::from).toList());
        assertThat(claimed).extracting(ClaimedEvent::id).containsExactly(id);
        assertThat(reload(id).getStatus()).isEqualTo(OutboxStatus.PROCESSING);

        // Recovery (timeout 0 here, 2 min in production) puts it back in the queue, as one attempt.
        assertThat(relay.recoverStuck(Duration.ZERO)).isGreaterThanOrEqualTo(1);
        OutboxEvent released = reload(id);
        assertThat(released.getStatus()).isEqualTo(OutboxStatus.PENDING);
        assertThat(released.getAttempts()).isEqualTo(1);
        assertThat(released.getLastError()).contains("Stuck in PROCESSING");

        // The "dead" instance was only slow: its late result (old attempts value) changes nothing.
        assertThat(outbox.markPublished(id, claimed.get(0).attempts())).isZero();
        assertThat(reload(id).getStatus()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void skipLockedLetsTwoRelaysClaimDifferentRowsWithoutWaiting() throws Exception {
        UUID first = newEvent();
        UUID second = newEvent();
        jdbc.update("UPDATE outbox_events SET next_attempt_at = 'epoch' WHERE id = ?", first);
        jdbc.update("UPDATE outbox_events SET next_attempt_at = 'epoch'::timestamptz + interval '1 second' WHERE id = ?", second);

        CountDownLatch aClaimed = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // Relay A claims and keeps its transaction (and the row lock) open.
            Future<List<UUID>> a = pool.submit(() -> tx.execute(s -> {
                List<UUID> ids = outbox.claimBatch("RABBITMQ", 1).stream().map(OutboxEventRepository.ClaimedRow::getId).toList();
                aClaimed.countDown();
                await(releaseA);
                return ids;
            }));
            assertThat(aClaimed.await(10, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            List<UUID> b = tx.execute(s -> outbox.claimBatch("RABBITMQ", 1).stream().map(OutboxEventRepository.ClaimedRow::getId).toList());
            long waitedMillis = (System.nanoTime() - start) / 1_000_000;
            releaseA.countDown();

            assertThat(a.get(10, TimeUnit.SECONDS)).containsExactly(first);
            assertThat(b).containsExactly(second);          // first was locked by A: skipped
            assertThat(waitedMillis).isLessThan(2_000);     // ...not waited for
        } finally {
            releaseA.countDown();
            pool.shutdownNow();
            jdbc.update("UPDATE outbox_events SET status = 'PUBLISHED' WHERE id IN (?, ?)", first, second);
        }
    }

    @Test
    void relayRefusesToRunInsideATransaction() {
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> relay.relayBatch(1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not run inside a transaction");
    }

    // ------------------------------------------------------------------ cleanup

    @Test
    void cleanerDeletesOnlyOldPublishedRows() {
        UUID oldPublished = newEvent();
        UUID recentPublished = newEvent();
        UUID oldFailed = newEvent();
        UUID oldPending = newEvent();
        jdbc.update("UPDATE outbox_events SET status = 'PUBLISHED', published_at = now(), created_at = now() - interval '8 days' WHERE id = ?", oldPublished);
        jdbc.update("UPDATE outbox_events SET status = 'PUBLISHED', published_at = now() WHERE id = ?", recentPublished);
        jdbc.update("UPDATE outbox_events SET status = 'FAILED', created_at = now() - interval '8 days' WHERE id = ?", oldFailed);
        jdbc.update("UPDATE outbox_events SET created_at = now() - interval '8 days' WHERE id = ?", oldPending);

        assertThat(cleaner.purgePublished()).isGreaterThanOrEqualTo(1);

        assertThat(outbox.findById(oldPublished)).isEmpty();
        assertThat(outbox.findById(recentPublished)).isPresent();
        assertThat(outbox.findById(oldFailed)).isPresent();      // kept for investigation
        assertThat(outbox.findById(oldPending)).isPresent();     // not delivered yet: never deleted
    }

    // ------------------------------------------------------------------ helpers

    private void brokerAccepts() {
        when(publisher.publish(anyList(), any())).thenAnswer(inv -> {
            List<ClaimedEvent> events = inv.getArgument(0);
            return events.stream().map(e -> new OutboxPublisher.Result(e.id(), true, null)).toList();
        });
    }

    private void brokerRejects() {
        when(publisher.publish(anyList(), any())).thenAnswer(inv -> {
            List<ClaimedEvent> events = inv.getArgument(0);
            return events.stream()
                    .map(e -> new OutboxPublisher.Result(e.id(), false, "Unroutable: NO_ROUTE (routing key x)"))
                    .toList();
        });
    }

    /** Makes this row the first one any claim picks (see class comment). */
    private void dueFirst(UUID eventId) {
        jdbc.update("UPDATE outbox_events SET next_attempt_at = 'epoch' WHERE id = ?", eventId);
    }

    private UUID newEvent() {
        UUID txId = cashService.cashIn(new CashCommand(alice.userId(), BigDecimal.ONE, null, null, key()))
                .response().transactionId();
        return single(txId).getId();
    }

    private OutboxEvent single(UUID transactionId) {
        List<OutboxEvent> rows = outbox.findByAggregateId(transactionId);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private OutboxEvent reload(UUID eventId) {
        return outbox.findById(eventId).orElseThrow();
    }

    private Instant dbNow() {
        return jdbc.queryForObject("SELECT now()", java.sql.Timestamp.class).toInstant();
    }

    private RegisterResponse register(String name) {
        String phone = "03" + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return registrationService.register(new RegisterRequest(phone, "secret123", null, name));
    }

    private void cashIn(RegisterResponse u, String amount) {
        cashService.cashIn(new CashCommand(u.userId(), new BigDecimal(amount), null, "seed", key()));
    }

    private UUID transfer(RegisterResponse from, RegisterResponse to, String amount) {
        return transferService.transferMoney(new TransferCommand(from.userId(), to.phone(), new BigDecimal(amount),
                null, "t", key())).response().transactionId();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

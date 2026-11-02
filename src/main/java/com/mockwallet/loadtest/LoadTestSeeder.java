package com.mockwallet.loadtest;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.security.JwtService;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.service.CashService;
import com.mockwallet.wallet.service.WalletService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Seeds users for JMeter. ONLY with profile "loadtest" and app.loadtest.seed-users > 0, and it
 * refuses to run unless the connected database name contains "loadtest" (never dev/test/prod).
 * <p>
 * Initial balances go through CashService (real CASH_IN + ledger), so reconciliation is clean
 * before the first request. Tokens are minted with JwtService (no login/BCrypt load).
 * Output files contain bearer tokens: they are secrets and loadtest/data/ is gitignored.
 */
@Slf4j
@Component
@Profile("loadtest")
@ConditionalOnExpression("${app.loadtest.seed-users:0} > 0")
class LoadTestSeeder implements ApplicationRunner {

    private final UserRepository userRepository;
    private final WalletService walletService;
    private final CashService cashService;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate tx;

    @PersistenceContext
    private EntityManager em;

    @Value("${app.loadtest.seed-users}") int seedUsers;
    @Value("${app.loadtest.initial-balance:1000000}") BigDecimal initialBalance;
    @Value("${app.loadtest.pin:482915}") String pin;
    @Value("${app.loadtest.pin-bcrypt-cost:10}") int pinCost;
    @Value("${app.loadtest.password:LoadTest123}") String password;
    @Value("${app.loadtest.drain.transfers:100}") int drainTransfers;
    @Value("${app.loadtest.drain.amount:10}") BigDecimal drainAmount;
    @Value("${app.loadtest.output-dir:loadtest/data}") String outputDir;

    LoadTestSeeder(UserRepository userRepository, WalletService walletService, CashService cashService,
                   JwtService jwtService, PasswordEncoder passwordEncoder, TransactionTemplate tx) {
        this.userRepository = userRepository;
        this.walletService = walletService;
        this.cashService = cashService;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.tx = tx;
    }

    record Seeded(UUID userId, String phone, String token) {
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        String db = (String) em.createNativeQuery("SELECT current_database()").getSingleResult();
        if (!db.contains("loadtest")) {
            throw new IllegalStateException("Refusing to seed database '" + db + "': its name must contain 'loadtest'");
        }
        long start = System.currentTimeMillis();
        String passwordHash = passwordEncoder.encode(password);              // one hash, shared
        String pinHash = new BCryptPasswordEncoder(pinCost).encode(pin);     // cost 10 = prod-like, 4 = DB-focused
        long base = userRepository.count();                                   // re-runs append new users

        List<Seeded> users = new ArrayList<>();
        for (int i = 0; i < seedUsers; i++) {
            users.add(create(base + i, UserRole.USER, passwordHash, pinHash, initialBalance));
        }
        Seeded hotReceiver = create(base + seedUsers, UserRole.USER, passwordHash, pinHash, BigDecimal.ZERO);
        Seeded drainSource = create(base + seedUsers + 1, UserRole.USER, passwordHash, pinHash,
                drainAmount.multiply(BigDecimal.valueOf(drainTransfers)));        // enough for exactly N transfers
        Seeded dupSender = create(base + seedUsers + 2, UserRole.USER, passwordHash, pinHash, initialBalance);
        Seeded admin = create(base + seedUsers + 3, UserRole.ADMIN, passwordHash, pinHash, BigDecimal.ZERO);

        Path dir = Path.of(outputDir);
        Files.createDirectories(dir);
        try (Writer w = Files.newBufferedWriter(dir.resolve("users.csv"), StandardCharsets.UTF_8)) {
            w.write("token,phone\n");
            for (Seeded s : users) w.write(s.token() + "," + s.phone() + "\n");
        }
        // Receivers rotated by half the list, so the i-th sender and i-th receiver are different people.
        try (Writer w = Files.newBufferedWriter(dir.resolve("receivers.csv"), StandardCharsets.UTF_8)) {
            w.write("receiverPhone\n");
            for (int i = 0; i < users.size(); i++) w.write(users.get((i + users.size() / 2) % users.size()).phone() + "\n");
        }
        try (Writer w = Files.newBufferedWriter(dir.resolve("loadtest.properties"), StandardCharsets.UTF_8)) {
            w.write("# Generated by LoadTestSeeder. Contains bearer tokens: do not commit.\n");
            w.write("pin=" + pin + "\n");
            w.write("hot.phone=" + hotReceiver.phone() + "\n");
            w.write("drain.token=" + drainSource.token() + "\n");
            w.write("drain.amount=" + drainAmount.toPlainString() + "\n");
            w.write("drain.receiver=" + users.get(0).phone() + "\n");
            w.write("dup.token=" + dupSender.token() + "\n");
            w.write("dup.receiver=" + users.get(1).phone() + "\n");
            w.write("admin.token=" + admin.token() + "\n");
        }
        try (Writer w = Files.newBufferedWriter(dir.resolve("ids.properties"), StandardCharsets.UTF_8)) {
            w.write("hot_user_id=" + hotReceiver.userId() + "\n");
            w.write("drain_user_id=" + drainSource.userId() + "\n");
            w.write("dup_user_id=" + dupSender.userId() + "\n");
        }
        // Counts only: never log tokens.
        log.info("Load test seed done: {} users (+ hot receiver, drain source, dup sender, admin) in {} ms, files in {}",
                seedUsers, System.currentTimeMillis() - start, dir.toAbsolutePath());
    }

    private Seeded create(long index, UserRole role, String passwordHash, String pinHash, BigDecimal funds) {
        String phone = "08" + String.format("%08d", index);
        UUID userId = tx.execute(s -> {
            User u = userRepository.save(User.builder()
                    .phone(phone).fullName("Load " + index).passwordHash(passwordHash).pinHash(pinHash)
                    .role(role).status(UserStatus.ACTIVE).build());
            walletService.createWallet(u.getId(), "VND");
            return u.getId();
        });
        if (funds.signum() > 0) {
            cashService.cashIn(new CashCommand(userId, funds, null, "loadtest seed", UUID.randomUUID().toString()));
        }
        return new Seeded(userId, phone, jwtService.issue(userId, role.name()).token());
    }
}

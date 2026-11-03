package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.wallet.service.WalletService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.util.regex.Pattern;

/**
 * Creates the FIRST administrator from ADMIN_BOOTSTRAP_PHONE + ADMIN_BOOTSTRAP_PASSWORD_HASH
 * (a BCrypt hash generated offline, see docs/admin-bootstrap.md). Never sees a raw password.
 * <ul>
 *   <li>Does nothing when the variables are empty, or when any ADMIN already exists (re-runs are no-ops).</li>
 *   <li>Refuses to promote an existing account with that phone: without phone verification,
 *       someone else could have registered it first.</li>
 * </ul>
 */
@Slf4j
@Component
class AdminBootstrap implements ApplicationRunner {

    private static final Pattern BCRYPT = Pattern.compile("^\\$2[aby]?\\$\\d{2}\\$[./A-Za-z0-9]{53}$");
    private static final Pattern PHONE = Pattern.compile(RegisterRequest.PHONE_REGEX);

    private final UserRepository userRepository;
    private final WalletService walletService;
    private final TransactionOperations tx;
    private final String phone;
    private final String passwordHash;

    AdminBootstrap(UserRepository userRepository, WalletService walletService, TransactionOperations tx,
                   @Value("${app.admin.bootstrap.phone:}") String phone,
                   @Value("${app.admin.bootstrap.password-hash:}") String passwordHash) {
        this.userRepository = userRepository;
        this.walletService = walletService;
        this.tx = tx;
        this.phone = phone == null ? "" : phone.trim();
        this.passwordHash = passwordHash == null ? "" : passwordHash.trim();
    }

    @Override
    public void run(ApplicationArguments args) {
        bootstrap();
    }

    /** @return true if an admin was created */
    boolean bootstrap() {
        if (phone.isEmpty() && passwordHash.isEmpty()) {
            return false;
        }
        if (phone.isEmpty() || passwordHash.isEmpty()) {
            throw new IllegalStateException("Set both ADMIN_BOOTSTRAP_PHONE and ADMIN_BOOTSTRAP_PASSWORD_HASH, or neither");
        }
        if (!PHONE.matcher(phone).matches()) {
            throw new IllegalStateException("ADMIN_BOOTSTRAP_PHONE is not a valid Vietnamese mobile number");
        }
        if (!BCRYPT.matcher(passwordHash).matches()) {
            // Most common cause: the .env value was not single-quoted and the shell expanded "$2a$10$...".
            throw new IllegalStateException("ADMIN_BOOTSTRAP_PASSWORD_HASH is not a BCrypt hash (single-quote it in .env)");
        }
        if (userRepository.existsByRole(UserRole.ADMIN)) {
            log.info("Admin bootstrap skipped: an ADMIN already exists (you can now remove the ADMIN_BOOTSTRAP_* variables)");
            return false;
        }
        String normalized = PhoneNumbers.normalize(phone);
        if (userRepository.existsByPhone(normalized)) {
            throw new IllegalStateException("Admin bootstrap refused: phone " + PhoneNumbers.mask(normalized)
                    + " already belongs to an account; it will not be promoted");
        }
        tx.executeWithoutResult(s -> {
            User admin = userRepository.save(User.builder()
                    .phone(normalized).fullName("Administrator").passwordHash(passwordHash)
                    .role(UserRole.ADMIN).status(UserStatus.ACTIVE).build());
            walletService.createWallet(admin.getId(), "VND");
        });
        log.info("Admin bootstrap: created ADMIN {}", PhoneNumbers.mask(normalized)); // masked, never the hash
        return true;
    }
}

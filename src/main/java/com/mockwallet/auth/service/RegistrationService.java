package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.exception.DuplicateUserException;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ConstraintViolations;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class RegistrationService {

    public static final String DEFAULT_CURRENCY = "VND";
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final WalletService walletService;
    private final PasswordEncoder passwordEncoder;

    /** Creates the user and its VND wallet in ONE transaction: both exist, or neither. */
    @Transactional(rollbackFor = Exception.class)
    public RegisterResponse register(RegisterRequest request) {
        String phone = normalizePhone(request.phone());
        String email = normalizeEmail(request.email());
        if (request.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            // BCrypt silently ignores everything past 72 bytes; reject instead of truncating.
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Password must be at most 72 bytes");
        }

        // Fast path for the common case. NOT a guarantee: two concurrent requests can both
        // pass these checks. The unique constraints below are the real guard.
        if (userRepository.existsByPhone(phone)) {
            throw DuplicateUserException.phone();
        }
        if (email != null && userRepository.existsByEmail(email)) {
            throw DuplicateUserException.email();
        }

        User user = User.builder()
                .phone(phone)
                .email(email)
                .fullName(request.fullName().trim())
                .passwordHash(passwordEncoder.encode(request.password()))
                .role(UserRole.USER)                 // never taken from the client
                .status(UserStatus.ACTIVE)
                .build();
        try {
            // Flush now so a unique violation surfaces HERE (and can be translated),
            // not at commit time outside this method.
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw translateDuplicate(e);
        }

        var walletId = walletService.createWallet(user.getId(), DEFAULT_CURRENCY);

        return new RegisterResponse(user.getId(), user.getPhone(), user.getEmail(), user.getFullName(),
                user.getRole().name(), walletId, DEFAULT_CURRENCY, user.getCreatedAt());
    }

    /** +84912345678 and 0912345678 are the same number: always store the 0-prefixed form. */
    static String normalizePhone(String phone) {
        String p = phone.trim();
        return p.startsWith("+84") ? "0" + p.substring(3) : p;
    }

    static String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static RuntimeException translateDuplicate(DataIntegrityViolationException e) {
        String constraint = ConstraintViolations.constraintName(e).orElse("");
        return switch (constraint) {
            case "uq_users_phone" -> DuplicateUserException.phone();
            case "uq_users_email" -> DuplicateUserException.email();
            default -> e;
        };
    }
}

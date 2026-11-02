package com.mockwallet.auth.service;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.exception.InvalidPinException;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Sets, changes and verifies the 6-digit transaction PIN. userId always comes from the JWT.
 * <p>
 * Nothing here is @Transactional at method level: Redis (attempt limits) and BCrypt (~50 ms)
 * must not run while a DB connection is held. Only the final PIN hash write runs in a
 * short transaction.
 */
@Service
@RequiredArgsConstructor
public class PinService implements PinVerifier {

    private static final Pattern SIX_DIGITS = Pattern.compile("^\\d{6}$");

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PinAttemptGuard attemptGuard;
    private final TransactionOperations transactionOperations;

    public void setPin(UUID userId, String currentPin, String newPin) {
        validateNewPin(newPin);
        User user = loadActiveUser(userId);

        if (user.getPinHash() != null) {
            if (currentPin == null) {
                throw InvalidPinException.currentRequired();
            }
            // Same limiter as transfers: otherwise "change PIN" would be a free PIN-guessing oracle.
            checkPin(user, currentPin);
            if (currentPin.equals(newPin)) {
                throw InvalidPinException.weak("New PIN must be different from the current PIN");
            }
        }

        String newHash = passwordEncoder.encode(newPin); // CPU work, outside any transaction
        transactionOperations.executeWithoutResult(status ->
                userRepository.findById(userId).ifPresent(u -> u.setPinHash(newHash)));
    }

    /** Used before money moves (see TransferFacade). Not transactional, see class doc. */
    @Override
    public void verify(UUID userId, String pin) {
        if (pin == null || !SIX_DIGITS.matcher(pin).matches()) {
            throw InvalidPinException.incorrect();
        }
        User user = loadActiveUser(userId);
        if (user.getPinHash() == null) {
            throw InvalidPinException.notSet();
        }
        checkPin(user, pin);
    }

    /** Limit check (429, or 503 if Redis is down) BEFORE BCrypt; count wrong PINs; reset on success. */
    private void checkPin(User user, String pin) {
        attemptGuard.checkAllowed(user.getId());
        if (!passwordEncoder.matches(pin, user.getPinHash())) {
            attemptGuard.recordFailure(user.getId());
            throw InvalidPinException.incorrect();
        }
        attemptGuard.recordSuccess(user.getId());
    }

    private User loadActiveUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User", userId));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }
        return user;
    }

    /** 6 digits, and not trivially guessable (all same digit, or a straight sequence). */
    static void validateNewPin(String pin) {
        if (pin == null || !SIX_DIGITS.matcher(pin).matches()) {
            throw InvalidPinException.weak("PIN must be exactly 6 digits");
        }
        boolean allSame = pin.chars().distinct().count() == 1;
        boolean ascending = true;
        boolean descending = true;
        for (int i = 1; i < pin.length(); i++) {
            int diff = pin.charAt(i) - pin.charAt(i - 1);
            ascending &= diff == 1;
            descending &= diff == -1;
        }
        if (allSame || ascending || descending) {
            throw InvalidPinException.weak("PIN is too easy to guess");
        }
    }
}

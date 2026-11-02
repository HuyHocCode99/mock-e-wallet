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
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Sets, changes and verifies the 6-digit transaction PIN. userId always comes from the JWT.
 * Wrong-PIN attempts are rate limited in Task 7B.
 */
@Service
@RequiredArgsConstructor
public class PinService implements PinVerifier {

    private static final Pattern SIX_DIGITS = Pattern.compile("^\\d{6}$");

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(rollbackFor = Exception.class)
    public void setPin(UUID userId, String currentPin, String newPin) {
        validateNewPin(newPin);

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User", userId));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }

        if (user.getPinHash() != null) {
            if (currentPin == null) {
                throw InvalidPinException.currentRequired();
            }
            if (!passwordEncoder.matches(currentPin, user.getPinHash())) {
                throw InvalidPinException.incorrect();
            }
            if (currentPin.equals(newPin)) {
                throw InvalidPinException.weak("New PIN must be different from the current PIN");
            }
        }

        user.setPinHash(passwordEncoder.encode(newPin));
    }

    /**
     * NOT @Transactional: findById runs in its own short transaction, then BCrypt (~50 ms CPU)
     * runs without holding a DB connection or any row lock.
     */
    @Override
    public void verify(UUID userId, String pin) {
        if (pin == null || !SIX_DIGITS.matcher(pin).matches()) {
            throw InvalidPinException.incorrect();
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User", userId));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }
        if (user.getPinHash() == null) {
            throw InvalidPinException.notSet();
        }
        if (!passwordEncoder.matches(pin, user.getPinHash())) {
            throw InvalidPinException.incorrect();
        }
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

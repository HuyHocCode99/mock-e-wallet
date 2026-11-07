package com.mockwallet.auth.service;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.exception.InvalidPinException;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Duration;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PinServiceTest {

    @Mock UserRepository userRepository;
    @Mock PinAttemptGuard attemptGuard;
    // Real BCrypt at the minimum cost (4) so hashing is actually exercised but fast.
    final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    PinService service;
    User user;

    @BeforeEach
    void setUp() {
        service = new PinService(userRepository, encoder, attemptGuard, TransactionOperations.withoutTransaction());
        user = User.builder().id(UUID.randomUUID()).phone("0912345678").fullName("A").passwordHash("x").build();
    }

    private void userExists() {
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    }

    /** Behaves like the SQL compare-and-set: writes only if the hash is still the one the service read. */
    private void compareAndSetLikeTheDatabase() {
        when(userRepository.updatePinHashIfUnchanged(eq(user.getId()), any(), anyString())).thenAnswer(inv -> {
            if (!Objects.equals(inv.getArgument(1), user.getPinHash()) || user.getStatus() != UserStatus.ACTIVE) {
                return 0;
            }
            user.setPinHash(inv.getArgument(2));
            return 1;
        });
    }

    @Test
    void firstPinIsStoredAsBcryptHashNotPlainText() {
        userExists();
        compareAndSetLikeTheDatabase();
        service.setPin(user.getId(), null, "482915");

        assertThat(user.getPinHash()).startsWith("$2a$").doesNotContain("482915");
        assertThat(encoder.matches("482915", user.getPinHash())).isTrue();
    }

    @Test
    void changingPinRequiresCurrentPin() {
        user.setPinHash(encoder.encode("482915"));
        userExists();

        assertThatThrownBy(() -> service.setPin(user.getId(), null, "730264"))
                .isInstanceOf(InvalidPinException.class).hasMessageContaining("Current PIN is required");
    }

    @Test
    void wrongCurrentPinIsRejectedAndHashUnchanged() {
        String oldHash = encoder.encode("482915");
        user.setPinHash(oldHash);
        userExists();

        assertThatThrownBy(() -> service.setPin(user.getId(), "000001", "730264"))
                .isInstanceOf(InvalidPinException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_PIN);
        assertThat(user.getPinHash()).isEqualTo(oldHash);
        verify(attemptGuard).beginAttempt(user.getId()); // change-PIN shares the PIN limiter (counted before BCrypt)
        verify(attemptGuard, never()).recordSuccess(any());
    }

    @Test
    void correctPinClearsTheFailureCounter() {
        user.setPinHash(encoder.encode("482915"));
        userExists();
        service.verify(user.getId(), "482915");
        verify(attemptGuard).beginAttempt(user.getId());
        verify(attemptGuard).recordSuccess(user.getId());
    }

    @Test
    void lockedOutUserIsRejectedBeforeAnyBcryptWork() {
        PasswordEncoder spyEncoder = org.mockito.Mockito.spy(encoder);
        service = new PinService(userRepository, spyEncoder, attemptGuard, TransactionOperations.withoutTransaction());
        user.setPinHash(encoder.encode("482915"));
        userExists();
        org.mockito.Mockito.doThrow(RetryableBusinessException.tooManyAttempts(Duration.ofMinutes(30)))
                .when(attemptGuard).beginAttempt(user.getId());

        assertThatThrownBy(() -> service.verify(user.getId(), "482915"))
                .isInstanceOf(RetryableBusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
        verify(spyEncoder, never()).matches(any(), any());
    }

    @Test
    void correctCurrentPinChangesPin() {
        user.setPinHash(encoder.encode("482915"));
        userExists();
        compareAndSetLikeTheDatabase();

        service.setPin(user.getId(), "482915", "730264");

        assertThat(encoder.matches("730264", user.getPinHash())).isTrue();
        assertThat(encoder.matches("482915", user.getPinHash())).isFalse();
    }

    @Test
    void newPinMustDifferFromCurrent() {
        user.setPinHash(encoder.encode("482915"));
        userExists();
        assertThatThrownBy(() -> service.setPin(user.getId(), "482915", "482915"))
                .extracting("errorCode").isEqualTo(ErrorCode.WEAK_PIN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345", "1234567", "12a456", "000000", "999999", "123456", "456789", "654321", "012345"})
    void malformedOrTrivialPinsAreRejectedWithoutTouchingTheDatabase(String pin) {
        assertThatThrownBy(() -> service.setPin(user.getId(), null, pin))
                .isInstanceOf(InvalidPinException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.WEAK_PIN);
    }

    @Test
    void lockedUserCannotSetPin() {
        user.setStatus(UserStatus.LOCKED);
        userExists();
        assertThatThrownBy(() -> service.setPin(user.getId(), null, "482915"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_NOT_ACTIVE);
    }

    /** F3: another session set a PIN while this request was hashing: refused, never overwritten. */
    @Test
    void pinSetElsewhereMeanwhileIsAConflictNotAnOverwrite() {
        userExists();
        String setMeanwhile = encoder.encode("730264");
        when(userRepository.updatePinHashIfUnchanged(eq(user.getId()), isNull(), anyString())).thenAnswer(inv -> {
            user.setPinHash(setMeanwhile);   // the other request committed first
            return 0;
        });

        assertThatThrownBy(() -> service.setPin(user.getId(), null, "482915"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.DATA_CONFLICT);
        assertThat(user.getPinHash()).isEqualTo(setMeanwhile);
    }

    /** F1/F3: an admin locked the account while this request was hashing: the PIN is not written. */
    @Test
    void accountLockedMeanwhileRefusesThePinChange() {
        user.setPinHash(encoder.encode("482915"));
        String before = user.getPinHash();
        userExists();
        when(userRepository.updatePinHashIfUnchanged(eq(user.getId()), eq(before), anyString())).thenAnswer(inv -> {
            user.setStatus(UserStatus.LOCKED);   // the admin committed first
            return 0;
        });

        assertThatThrownBy(() -> service.setPin(user.getId(), "482915", "730264"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_NOT_ACTIVE);
        assertThat(user.getPinHash()).isEqualTo(before);
    }
}

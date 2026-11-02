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
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PinServiceTest {

    @Mock UserRepository userRepository;
    // Real BCrypt at the minimum cost (4) so hashing is actually exercised but fast.
    final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    PinService service;
    User user;

    @BeforeEach
    void setUp() {
        service = new PinService(userRepository, encoder);
        user = User.builder().id(UUID.randomUUID()).phone("0912345678").fullName("A").passwordHash("x").build();
    }

    private void userExists() {
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
    }

    @Test
    void firstPinIsStoredAsBcryptHashNotPlainText() {
        userExists();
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
    }

    @Test
    void correctCurrentPinChangesPin() {
        user.setPinHash(encoder.encode("482915"));
        userExists();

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
}

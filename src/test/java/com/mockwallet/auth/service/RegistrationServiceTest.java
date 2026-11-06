package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.exception.DuplicateUserException;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.wallet.service.WalletService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceTest {

    @Mock UserRepository userRepository;
    @Mock WalletService walletService;
    @Mock PasswordEncoder passwordEncoder;
    @Mock PlatformTransactionManager transactionManager;   // TransactionTemplate runs the callback directly

    RegistrationService service;

    @BeforeEach
    void setUp() {
        service = new RegistrationService(userRepository, walletService, passwordEncoder, transactionManager);
    }

    private static RegisterRequest req(String phone, String email) {
        return new RegisterRequest(phone, "secret123", email, "  Nguyen Van A  ");
    }

    private void saveAssignsId() {
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });
    }

    @Test
    void registersUserWithHashedPasswordRoleUserAndCreatesVndWallet() {
        UUID walletId = UUID.randomUUID();
        when(passwordEncoder.encode("secret123")).thenReturn("$2a$10$hash");
        saveAssignsId();
        when(walletService.createWallet(any(), eq("VND"))).thenReturn(walletId);

        RegisterResponse r = service.register(req("0912345678", "A@Example.com "));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("$2a$10$hash"); // never the raw password
        assertThat(saved.getValue().getRole()).isEqualTo(UserRole.USER);
        assertThat(saved.getValue().getEmail()).isEqualTo("a@example.com");
        assertThat(saved.getValue().getFullName()).isEqualTo("Nguyen Van A");
        verify(walletService).createWallet(saved.getValue().getId(), "VND");
        assertThat(r.walletId()).isEqualTo(walletId);
        assertThat(r.role()).isEqualTo("USER");
    }

    @Test
    void normalizesPlus84PhoneBeforeDuplicateCheckAndSave() {
        when(passwordEncoder.encode(anyString())).thenReturn("h");
        saveAssignsId();

        RegisterResponse r = service.register(req("+84912345678", null));

        verify(userRepository).existsByPhone("0912345678");
        verify(userRepository, never()).existsByEmail(any());
        assertThat(r.phone()).isEqualTo("0912345678");
        assertThat(r.email()).isNull();
    }

    @Test
    void duplicatePhoneFoundByPreCheckStopsBeforeHashingOrSaving() {
        when(userRepository.existsByPhone("0912345678")).thenReturn(true);

        assertThatThrownBy(() -> service.register(req("0912345678", null)))
                .isInstanceOf(DuplicateUserException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.PHONE_ALREADY_EXISTS);
        verifyNoInteractions(passwordEncoder, walletService);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void duplicateEmailIsRejected() {
        when(userRepository.existsByEmail("a@example.com")).thenReturn(true);
        assertThatThrownBy(() -> service.register(req("0912345678", "a@example.com")))
                .extracting("errorCode").isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
    }

    @Test
    void raceLostOnUniqueIndexIsTranslatedToDuplicate() {
        when(passwordEncoder.encode(anyString())).thenReturn("h");
        when(userRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup",
                new ConstraintViolationException("dup", new SQLException("dup", "23505"), "uq_users_phone")));

        assertThatThrownBy(() -> service.register(req("0912345678", null)))
                .isInstanceOf(DuplicateUserException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.PHONE_ALREADY_EXISTS);
        verifyNoInteractions(walletService);
    }

    @Test
    void otherIntegrityErrorsAreNotDisguisedAsDuplicates() {
        when(passwordEncoder.encode(anyString())).thenReturn("h");
        DataIntegrityViolationException other = new DataIntegrityViolationException("x",
                new ConstraintViolationException("x", new SQLException("x", "23514"), "ck_users_role"));
        when(userRepository.saveAndFlush(any())).thenThrow(other);

        assertThatThrownBy(() -> service.register(req("0912345678", null))).isSameAs(other);
    }

    @Test
    void passwordLongerThan72BytesIsRejected() {
        // 56 characters (passes @Size(max = 72)) but 84 UTF-8 bytes: "ậ" and "ẩ" are 3 bytes each
        String longPw = "mậtkhẩu1".repeat(7);
        assertThat(longPw).hasSizeLessThan(72);
        assertThat(longPw.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSizeGreaterThan(72);
        assertThatThrownBy(() -> service.register(new RegisterRequest("0912345678", longPw, null, "A")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("72 bytes");
        verifyNoInteractions(passwordEncoder);
    }
}

package com.mockwallet.auth.service;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.wallet.service.WalletService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionOperations;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminBootstrapTest {

    static final String HASH = new BCryptPasswordEncoder(4).encode("a-long-admin-password");

    final UserRepository users = mock(UserRepository.class);
    final WalletService wallets = mock(WalletService.class);

    private AdminBootstrap bootstrap(String phone, String hash) {
        return new AdminBootstrap(users, wallets, TransactionOperations.withoutTransaction(), phone, hash);
    }

    @Test
    void createsTheFirstAdminWithTheGivenHashAndAWallet() {
        when(users.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(users.save(any(User.class))).thenAnswer(i -> { User u = i.getArgument(0); u.setId(UUID.randomUUID()); return u; });

        assertThat(bootstrap("+84900000001", HASH).bootstrap()).isTrue();

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).save(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(saved.getValue().getPhone()).isEqualTo("0900000001");
        assertThat(saved.getValue().getPasswordHash()).isEqualTo(HASH);
        verify(wallets).createWallet(saved.getValue().getId(), "VND");
    }

    @Test
    void doesNothingWhenNotConfiguredOrWhenAnAdminExists() {
        assertThat(bootstrap("", "").bootstrap()).isFalse();
        when(users.existsByRole(UserRole.ADMIN)).thenReturn(true);
        assertThat(bootstrap("0900000001", HASH).bootstrap()).isFalse();
        verify(users, never()).save(any());
    }

    @Test
    void refusesToPromoteAnExistingAccount() {
        when(users.existsByRole(UserRole.ADMIN)).thenReturn(false);
        when(users.existsByPhone("0900000001")).thenReturn(true);
        assertThatThrownBy(() -> bootstrap("0900000001", HASH).bootstrap()).hasMessageContaining("will not be promoted");
        verify(users, never()).save(any());
    }

    @Test
    void rejectsBadConfiguration() {
        assertThatThrownBy(() -> bootstrap("0900000001", "").bootstrap()).hasMessageContaining("both");
        // what a shell leaves of an unquoted "$2a$10$..." value
        assertThatThrownBy(() -> bootstrap("0900000001", "a0.KXqB").bootstrap()).hasMessageContaining("single-quote");
        assertThatThrownBy(() -> bootstrap("12345", HASH).bootstrap()).hasMessageContaining("mobile number");
    }
}

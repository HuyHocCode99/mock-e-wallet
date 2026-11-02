package com.mockwallet.wallet.entity;

import com.mockwallet.wallet.exception.InsufficientFundsException;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * balance is a cached SUM(CREDIT) - SUM(DEBIT) of ledger_entries.
 * It can only change through {@link #credit} / {@link #debit}, which must be called
 * on a row locked with SELECT ... FOR UPDATE, in the same transaction that writes
 * the matching ledger entries.
 */
@Entity
@Table(name = "wallets")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Wallet {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** Owner (auth module), by id only. NULL for SYSTEM wallets (ck_wallets_owner). */
    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "wallet_type", nullable = false, updatable = false, length = 10)
    private WalletType walletType = WalletType.USER;

    /** e.g. SYSTEM_CASH, SYSTEM_FEE. NULL for USER wallets (ck_wallets_owner). */
    @Column(name = "system_code", unique = true, updatable = false, length = 30)
    private String systemCode;

    @Builder.Default
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currency = "VND";

    @Setter(AccessLevel.NONE)
    @Builder.Default
    @Column(name = "balance", nullable = false, precision = 19, scale = 4)
    private BigDecimal balance = BigDecimal.ZERO;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private WalletStatus status = WalletStatus.ACTIVE;

    @Setter(AccessLevel.NONE)
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Adds money (ledger CREDIT). */
    public void credit(BigDecimal amount) {
        requirePositive(amount);
        this.balance = this.balance.add(amount);
    }

    /**
     * Removes money (ledger DEBIT).
     * USER wallets may not go below zero (ck_wallets_balance); SYSTEM wallets may.
     */
    public void debit(BigDecimal amount) {
        requirePositive(amount);
        BigDecimal newBalance = this.balance.subtract(amount);
        if (walletType == WalletType.USER && newBalance.signum() < 0) {
            throw new InsufficientFundsException(id, balance, amount);
        }
        this.balance = newBalance;
    }

    private static void requirePositive(BigDecimal amount) {
        Objects.requireNonNull(amount, "amount must not be null");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be > 0, got " + amount.toPlainString());
        }
    }

    /*
     * Lombok would otherwise generate a public balance(BigDecimal) on the builder,
     * letting callers create a wallet with an arbitrary balance. Declaring it private
     * here stops Lombok from generating it; new wallets always start at ZERO.
     */
    public static class WalletBuilder {
        @SuppressWarnings("unused")
        private WalletBuilder balance(BigDecimal balance) {
            throw new UnsupportedOperationException("balance can only change via credit/debit");
        }
    }
}

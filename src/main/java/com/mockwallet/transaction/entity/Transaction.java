package com.mockwallet.transaction.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Row-level rules (ck_tx_wallets, ck_tx_sched_pair, ck_tx_reversal, amount > 0)
 * are enforced by PostgreSQL; the service layer validates them before saving.
 */
@Entity
@Table(name = "transactions")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false, length = 20)
    private TransactionType type;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    @Setter(AccessLevel.NONE)   // booked once (builder); afterwards only markReversed() may change it
    private TransactionStatus status = TransactionStatus.PENDING;

    @Builder.Default
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount = BigDecimal.ZERO;

    @Builder.Default
    @Column(name = "fee_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal feeAmount = BigDecimal.ZERO;

    @Builder.Default
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currency = "VND";

    // ---- cross-module references: plain UUIDs, no JPA associations ----

    @Column(name = "source_wallet_id", updatable = false)
    private UUID sourceWalletId;

    @Column(name = "destination_wallet_id", updatable = false)
    private UUID destinationWalletId;

    @Column(name = "initiated_by", nullable = false, updatable = false)
    private UUID initiatedBy;

    @Column(name = "scheduled_transfer_id", updatable = false)
    private UUID scheduledTransferId;

    @Column(name = "scheduled_run_at", updatable = false)
    private Instant scheduledRunAt;

    @Column(name = "reversal_of_id", updatable = false)
    private UUID reversalOfId;

    @Column(name = "description", length = 255)
    private String description;

    @Column(name = "failure_reason", length = 255)
    private String failureReason;

    @Column(name = "completed_at")
    private Instant completedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * The only change ever made to a booked transaction: COMPLETED -> REVERSED, in the same database
     * transaction as its REVERSAL row. ReversalService checks first to answer with the right error code
     * (409 TRANSACTION_ALREADY_REVERSED, 422 TRANSACTION_NOT_REVERSIBLE); this guard stops any other path.
     */
    public void markReversed() {
        if (status != TransactionStatus.COMPLETED) {
            throw new IllegalStateException("Only a COMPLETED transaction can be reversed, was " + status);
        }
        status = TransactionStatus.REVERSED;
    }
}

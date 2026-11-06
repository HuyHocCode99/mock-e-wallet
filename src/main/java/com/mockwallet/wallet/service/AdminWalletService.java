package com.mockwallet.wallet.service;

import com.mockwallet.infrastructure.audit.AdminAuditService;
import com.mockwallet.infrastructure.audit.AuditActions;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.wallet.dto.AdminWalletView;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.entity.WalletStatus;
import com.mockwallet.wallet.entity.WalletType;
import com.mockwallet.wallet.exception.WalletNotFoundException;
import com.mockwallet.wallet.repository.WalletRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Freeze / unfreeze. The wallet row is locked (SELECT ... FOR UPDATE) before its status changes,
 * so a freeze waits for an in-flight transfer on that wallet to commit and is then seen by
 * every later transfer, which re-checks the status on its own locked row.
 * There is deliberately no way to change a balance here: balances only move through ledger postings.
 */
@Service
@RequiredArgsConstructor
public class AdminWalletService {

    private final WalletRepository walletRepository;
    private final IdempotencyService idempotencyService;
    private final AdminAuditService audit;

    @Transactional(readOnly = true)
    public AdminWalletView get(UUID walletId) {
        return view(walletRepository.findById(walletId)
                .orElseThrow(() -> new WalletNotFoundException("Wallet not found")));
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse setStatus(UUID adminId, UUID walletId, WalletStatus newStatus, String reason,
                                        String idempotencyKey) {
        String hash = RequestHasher.sha256Hex(String.join("|", "WALLET_STATUS", walletId.toString(), newStatus.name(),
                Objects.toString(reason, "")));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            Wallet w = walletRepository.findByIdForUpdate(walletId)
                    .orElseThrow(() -> new WalletNotFoundException("Wallet not found"));
            if (w.getWalletType() == WalletType.SYSTEM) {
                // Freezing SYSTEM_CASH would stop every cash-in/out of every user.
                throw new BusinessException(ErrorCode.SYSTEM_WALLET_PROTECTED);
            }
            if (w.getStatus() == WalletStatus.CLOSED) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Closed wallets cannot be frozen or unfrozen");
            }
            WalletStatus old = w.getStatus();
            w.setStatus(newStatus);
            // No balance in the audit details (rule: audit rows never carry balances).
            audit.record(adminId, newStatus == WalletStatus.FROZEN ? AuditActions.WALLET_FREEZE : AuditActions.WALLET_UNFREEZE,
                    AuditActions.TARGET_WALLET, walletId, reason,
                    Map.of("from", old.name(), "to", newStatus.name(), "userId", String.valueOf(w.getUserId())));
            return ApiResponse.success(newStatus == WalletStatus.FROZEN ? "Wallet frozen" : "Wallet unfrozen", view(w));
        });
    }

    private static AdminWalletView view(Wallet w) {
        return new AdminWalletView(w.getId(), w.getUserId(), w.getWalletType().name(), w.getSystemCode(),
                w.getCurrency(), w.getBalance(), w.getStatus().name(), w.getUpdatedAt());
    }
}

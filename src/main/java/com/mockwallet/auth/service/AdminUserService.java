package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.AdminUserDetail;
import com.mockwallet.auth.dto.AdminUserView;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.audit.AdminAuditService;
import com.mockwallet.infrastructure.audit.AuditActions;
import com.mockwallet.infrastructure.common.Paging;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final UserRepository userRepository;
    private final WalletService walletService;
    private final IdempotencyService idempotencyService;
    private final AdminAuditService audit;
    private final RefreshTokenService refreshTokenService;

    /** phone: prefix match (0... or +84...), LIKE wildcards in the input are escaped. All values are bound parameters. */
    @Transactional(readOnly = true)
    public PageResponse<AdminUserView> search(String phone, UserStatus status, int page, int size) {
        Specification<User> spec = Specification.where(null);
        if (phone != null && !phone.isBlank()) {
            String prefix = Paging.likePrefix(PhoneNumbers.normalize(phone));
            spec = spec.and((root, q, cb) -> cb.like(root.get("phone"), prefix, '\\'));
        }
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        return PageResponse.of(userRepository.findAll(spec, Paging.newestFirst(page, size, "createdAt")), AdminUserService::view);
    }

    @Transactional(readOnly = true)
    public AdminUserDetail get(UUID userId) {
        User u = userRepository.findById(userId).orElseThrow(() -> new NotFoundException("User not found"));
        return new AdminUserDetail(view(u), u.getPinHash() != null, walletService.findWalletView(userId, "VND").orElse(null));
    }

    /**
     * LOCKED blocks login immediately; an already issued token keeps working for reads for
     * at most 15 minutes, while every write (transfer, cash, PIN) re-checks the status in the DB.
     * Administrator accounts cannot be locked here (neither one's own nor another admin's): a
     * compromised admin could otherwise lock every other admin out. They are handled by operations,
     * like their creation (ADMIN_BOOTSTRAP_*). Every change is written to admin_audit_log.
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse setStatus(UUID adminId, UUID targetId, UserStatus newStatus, String reason,
                                        String idempotencyKey) {
        if (newStatus == UserStatus.LOCKED && adminId.equals(targetId)) {
            throw new BusinessException(ErrorCode.CANNOT_LOCK_SELF); // would lock the last admin out
        }
        String hash = RequestHasher.sha256Hex(String.join("|", "USER_STATUS", targetId.toString(), newStatus.name(),
                Objects.toString(reason, "")));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            // FOR UPDATE: serialized with any other writer of this user (F1); then only changed columns are written.
            User u = userRepository.findByIdForUpdate(targetId).orElseThrow(() -> new NotFoundException("User not found"));
            if (u.getStatus() == UserStatus.CLOSED) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Closed accounts cannot be locked or unlocked");
            }
            if (newStatus == UserStatus.LOCKED && u.getRole() == UserRole.ADMIN) {
                throw new BusinessException(ErrorCode.CANNOT_LOCK_ADMIN);
            }
            UserStatus old = u.getStatus();
            u.setStatus(newStatus);
            if (newStatus == UserStatus.LOCKED) {
                // Same transaction: a locked user can no longer obtain new access tokens.
                refreshTokenService.revokeAllForLockedUser(targetId);
            }
            audit.record(adminId, newStatus == UserStatus.LOCKED ? AuditActions.USER_LOCK : AuditActions.USER_UNLOCK,
                    AuditActions.TARGET_USER, targetId, reason, Map.of("from", old.name(), "to", newStatus.name()));
            return ApiResponse.success(newStatus == UserStatus.LOCKED ? "User locked" : "User unlocked", view(u));
        });
    }

    /**
     * USER <-> MERCHANT. Admins are left alone (no self-demotion, no way to create admins here).
     * The user's current JWT keeps its old role for at most 15 minutes; merchant APIs re-check
     * the role in the database anyway (MerchantOnly.EXPRESSION).
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse setRole(UUID adminId, UUID targetId, UserRole newRole, String reason, String idempotencyKey) {
        if (newRole != UserRole.USER && newRole != UserRole.MERCHANT) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Role must be USER or MERCHANT");
        }
        String hash = RequestHasher.sha256Hex(String.join("|", "USER_ROLE", targetId.toString(), newRole.name(),
                Objects.toString(reason, "")));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            // FOR UPDATE: serialized with any other writer of this user (F1); then only changed columns are written.
            User u = userRepository.findByIdForUpdate(targetId).orElseThrow(() -> new NotFoundException("User not found"));
            if (u.getRole() == UserRole.ADMIN) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The role of an administrator cannot be changed");
            }
            UserRole old = u.getRole();
            u.setRole(newRole);
            // MERCHANT -> USER: the webhook module stops delivering to this user's endpoints (it
            // re-checks MERCHANT + ACTIVE when queuing and before sending); they resume if promoted again.
            audit.record(adminId, AuditActions.USER_ROLE_CHANGE, AuditActions.TARGET_USER, targetId, reason,
                    Map.of("from", old.name(), "to", newRole.name()));
            return ApiResponse.success("Role changed", view(u));
        });
    }

    private static AdminUserView view(User u) {
        return new AdminUserView(u.getId(), u.getPhone(), u.getEmail(), u.getFullName(), u.getRole().name(),
                u.getStatus().name(), u.getCreatedAt());
    }
}

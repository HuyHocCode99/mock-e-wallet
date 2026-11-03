package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.AdminUserDetail;
import com.mockwallet.auth.dto.AdminUserView;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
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

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final UserRepository userRepository;
    private final WalletService walletService;
    private final IdempotencyService idempotencyService;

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
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse setStatus(UUID adminId, UUID targetId, UserStatus newStatus, String idempotencyKey) {
        if (newStatus == UserStatus.LOCKED && adminId.equals(targetId)) {
            throw new BusinessException(ErrorCode.CANNOT_LOCK_SELF); // would lock the last admin out
        }
        String hash = RequestHasher.sha256Hex(String.join("|", "USER_STATUS", targetId.toString(), newStatus.name()));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            User u = userRepository.findById(targetId).orElseThrow(() -> new NotFoundException("User not found"));
            if (u.getStatus() == UserStatus.CLOSED) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Closed accounts cannot be locked or unlocked");
            }
            u.setStatus(newStatus);
            return ApiResponse.success(newStatus == UserStatus.LOCKED ? "User locked" : "User unlocked", view(u));
        });
    }

    /**
     * USER <-> MERCHANT. Admins are left alone (no self-demotion, no way to create admins here).
     * The user's current JWT keeps its old role for at most 15 minutes; merchant APIs re-check
     * the role in the database anyway (MerchantOnly.EXPRESSION).
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse setRole(UUID adminId, UUID targetId, UserRole newRole, String idempotencyKey) {
        if (newRole != UserRole.USER && newRole != UserRole.MERCHANT) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Role must be USER or MERCHANT");
        }
        String hash = RequestHasher.sha256Hex(String.join("|", "USER_ROLE", targetId.toString(), newRole.name()));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            User u = userRepository.findById(targetId).orElseThrow(() -> new NotFoundException("User not found"));
            if (u.getRole() == UserRole.ADMIN) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The role of an administrator cannot be changed");
            }
            u.setRole(newRole);
            return ApiResponse.success("Role changed", view(u));
        });
    }

    private static AdminUserView view(User u) {
        return new AdminUserView(u.getId(), u.getPhone(), u.getEmail(), u.getFullName(), u.getRole().name(),
                u.getStatus().name(), u.getCreatedAt());
    }
}

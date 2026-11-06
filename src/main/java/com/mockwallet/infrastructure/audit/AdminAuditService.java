package com.mockwallet.infrastructure.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.common.Paging;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/**
 * Audit trail of admin write actions (Task 13 follow-up, table admin_audit_log from V5).
 * <p>
 * {@link #record} is MANDATORY: it joins the transaction of the action itself, so the audit row
 * commits if and only if the action commits. It is called inside IdempotencyService.execute(...),
 * i.e. only on the first execution, never on a replay.
 */
@Service
@RequiredArgsConstructor
public class AdminAuditService {

    public static final int MAX_REASON = 255;

    private final EntityManager entityManager;
    private final AdminAuditRepository repository;
    private final ObjectMapper objectMapper;

    /** @param details small map of ids/statuses/values; never balances, PINs, secrets or tokens */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID adminId, String action, String targetType, UUID targetId, String reason,
                       Map<String, ?> details) {
        entityManager.persist(AdminAuditEntry.builder()
                .id(UUID.randomUUID())
                .adminId(adminId)
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .reason(normalizeReason(reason))
                .details(details == null || details.isEmpty() ? null : objectMapper.valueToTree(details))
                .build());
    }

    /** Newest first. Every filter is optional and bound as a parameter. */
    @Transactional(readOnly = true)
    public PageResponse<AdminAuditView> search(UUID adminId, UUID targetId, String action, int page, int size) {
        Specification<AdminAuditEntry> spec = Specification.where(null);
        if (adminId != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("adminId"), adminId));
        }
        if (targetId != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("targetId"), targetId));
        }
        if (action != null && !action.isBlank()) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("action"), action.trim()));
        }
        return PageResponse.of(repository.findAll(spec, Paging.newestFirst(page, size, "createdAt")), AdminAuditView::of);
    }

    static String normalizeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String r = reason.strip();
        if (r.length() > MAX_REASON) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "reason must be at most " + MAX_REASON + " characters");
        }
        return r;
    }
}

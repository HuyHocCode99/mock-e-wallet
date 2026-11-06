package com.mockwallet.infrastructure.outbox;

import com.mockwallet.infrastructure.audit.AdminAuditService;
import com.mockwallet.infrastructure.audit.AuditActions;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Admin operations on the outbox: look at stuck/failed deliveries and send FAILED ones again once
 * the cause is fixed (broker back, merchant endpoint repaired). Re-sending is safe because every
 * consumer deduplicates on the event id. Nothing here touches money.
 */
@Service
@RequiredArgsConstructor
public class AdminOutboxService {

    static final int MAX_BULK_REQUEUE = 1000;

    private final OutboxEventRepository repository;
    private final IdempotencyService idempotencyService;
    private final AdminAuditService audit;

    @Transactional(readOnly = true)
    public PageResponse<AdminOutboxView> list(OutboxStatus status, int page, int size) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "updatedAt"));
        return PageResponse.of(repository.findByStatus(status, pageable), AdminOutboxView::of);
    }

    /** {"PENDING": {"RABBITMQ": 3}, "FAILED": {"WEBHOOK": 1}, ...} */
    @Transactional(readOnly = true)
    public Map<String, Map<String, Long>> summary() {
        Map<String, Map<String, Long>> result = new TreeMap<>();
        for (Object[] row : repository.countByStatusAndDestination()) {
            result.computeIfAbsent(((OutboxStatus) row[0]).name(), k -> new TreeMap<>())
                    .put(((OutboxDestination) row[1]).name(), (Long) row[2]);
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse requeue(UUID adminId, UUID eventId, String idempotencyKey) {
        String hash = RequestHasher.sha256Hex(String.join("|", "OUTBOX_REQUEUE", eventId.toString()));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            if (repository.requeueFailed(eventId, adminId.toString()) == 0) {
                if (!repository.existsById(eventId)) {
                    throw new NotFoundException("Outbox event not found");
                }
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Only FAILED events can be requeued");
            }
            audit.record(adminId, AuditActions.OUTBOX_REQUEUE, AuditActions.TARGET_OUTBOX_EVENT, eventId, null, null);
            return ApiResponse.success("Event requeued", AdminOutboxView.of(repository.findById(eventId).orElseThrow()));
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse requeueAllFailed(UUID adminId, String idempotencyKey) {
        String hash = RequestHasher.sha256Hex("OUTBOX_REQUEUE_ALL_FAILED");
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            int n = repository.requeueAllFailed(adminId.toString(), MAX_BULK_REQUEUE);
            audit.record(adminId, AuditActions.OUTBOX_REQUEUE_ALL, AuditActions.TARGET_OUTBOX_EVENT, null, null,
                    Map.of("requeued", n));
            return ApiResponse.success("Failed events requeued", Map.of("requeued", n, "limit", MAX_BULK_REQUEUE));
        });
    }
}

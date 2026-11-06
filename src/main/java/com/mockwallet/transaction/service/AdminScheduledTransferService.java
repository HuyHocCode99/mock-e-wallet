package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.audit.AdminAuditService;
import com.mockwallet.infrastructure.audit.AuditActions;
import com.mockwallet.infrastructure.common.Paging;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.transaction.dto.AdminScheduleView;
import com.mockwallet.transaction.entity.ScheduleStatus;
import com.mockwallet.transaction.entity.ScheduledTransfer;
import com.mockwallet.transaction.repository.ScheduledTransferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Admin side of scheduled transfers (Task 19 follow-up): search all schedules, and cancel one
 * (e.g. fraud suspected). Pausing/resuming stays the owner's decision. Two queries per page:
 * the schedules, then the phones of that page (no N+1).
 */
@Service
@RequiredArgsConstructor
public class AdminScheduledTransferService {

    private final ScheduledTransferRepository repository;
    private final IdempotencyService idempotencyService;
    private final AdminAuditService audit;

    @Transactional(readOnly = true)
    public PageResponse<AdminScheduleView> search(UUID userId, ScheduleStatus status, int page, int size) {
        Specification<ScheduledTransfer> spec = Specification.where(null);
        if (userId != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("userId"), userId));
        }
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status));
        }
        Page<ScheduledTransfer> result = repository.findAll(spec, Paging.newestFirst(page, size, "createdAt"));
        Map<UUID, ScheduledTransferRepository.AdminRow> phones = result.isEmpty() ? Map.of()
                : repository.adminPhones(result.map(ScheduledTransfer::getId).toList()).stream()
                        .collect(Collectors.toMap(ScheduledTransferRepository.AdminRow::getId, Function.identity()));
        return PageResponse.of(result, s -> view(s, phones.get(s.getId())));
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse cancel(UUID adminId, UUID scheduleId, String reason, String idempotencyKey) {
        String hash = RequestHasher.sha256Hex(String.join("|", "ADMIN_SCHEDULE_CANCEL", scheduleId.toString(),
                Objects.toString(reason, "")));
        return idempotencyService.execute(adminId, idempotencyKey, hash, 200, () -> {
            ScheduledTransfer s = repository.findByIdForUpdate(scheduleId)   // waits for a run in progress
                    .orElseThrow(() -> new NotFoundException("Scheduled transfer not found"));
            if (s.getStatus() != ScheduleStatus.ACTIVE && s.getStatus() != ScheduleStatus.PAUSED) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                        "Only an ACTIVE or PAUSED schedule can be cancelled");
            }
            ScheduleStatus old = s.getStatus();
            s.setStatus(ScheduleStatus.CANCELLED);
            repository.flush();
            audit.record(adminId, AuditActions.SCHEDULE_CANCEL, AuditActions.TARGET_SCHEDULE, scheduleId, reason,
                    Map.of("from", old.name(), "userId", s.getUserId().toString()));
            List<ScheduledTransferRepository.AdminRow> phones = repository.adminPhones(List.of(scheduleId));
            return ApiResponse.success("Scheduled transfer cancelled", view(s, phones.isEmpty() ? null : phones.get(0)));
        });
    }

    private static AdminScheduleView view(ScheduledTransfer s, ScheduledTransferRepository.AdminRow row) {
        return AdminScheduleView.of(s, row == null ? null : row.getOwnerPhone(), row == null ? null : row.getReceiverPhone());
    }
}

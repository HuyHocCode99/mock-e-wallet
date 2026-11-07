package com.mockwallet.transaction.service;

import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.transaction.dto.CreateScheduleRequest;
import com.mockwallet.transaction.dto.ScheduleView;
import com.mockwallet.transaction.entity.ScheduleStatus;
import com.mockwallet.transaction.entity.ScheduleType;
import com.mockwallet.transaction.entity.ScheduledTransfer;
import com.mockwallet.transaction.exception.InvalidTransferException;
import com.mockwallet.transaction.repository.ScheduledTransferRepository;
import com.mockwallet.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The user's side of scheduled transfers: create (PIN already checked by ScheduledTransferFacade),
 * list, pause, resume, cancel. Running them is ScheduledTransferRunner's job.
 * State changes lock the schedule row, so they wait for a run in progress and cannot interleave with it.
 */
@Service
@RequiredArgsConstructor
public class ScheduledTransferService {

    static final Duration MIN_LEAD = Duration.ofMinutes(1);
    static final Duration MAX_AHEAD = Duration.ofDays(366);

    private final ScheduledTransferRepository repository;
    private final UserQueryService userQueryService;
    private final WalletService walletService;
    private final IdempotencyService idempotencyService;
    private final ScheduleProperties properties;
    private final Clock clock;

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse create(UUID userId, CreateScheduleRequest req, String key) {
        BigDecimal amount = TransferService.validateAmount(req.amount());
        String currency = TransferService.validateCurrency(req.currency() == null ? "VND" : req.currency());
        String phone = TransferService.validatePhone(req.receiverPhone());
        String description = TransferService.validateDescription(req.description());
        ScheduleType type = ScheduleType.valueOf(req.scheduleType());
        Instant now = clock.instant();

        // Validation before the idempotency claim stores anything.
        Instant firstRun;
        String cron = null;
        if (type == ScheduleType.ONCE) {
            if (req.runAt() == null || req.cron() != null || req.endAt() != null || req.maxRuns() != null) {
                throw invalid("ONCE needs runAt, and no cron, endAt or maxRuns");
            }
            firstRun = req.runAt().truncatedTo(ChronoUnit.SECONDS);
            if (firstRun.isBefore(now.plus(MIN_LEAD)) || firstRun.isAfter(now.plus(MAX_AHEAD))) {
                throw invalid("runAt must be between 1 minute and 366 days from now");
            }
        } else {
            if (req.runAt() != null) {
                throw invalid("RECURRING takes a cron expression, not runAt");
            }
            CronExpression expression = ScheduleCalendar.parse(req.cron());
            ScheduleCalendar.requireMinInterval(expression, now, properties.zoneId(), properties.minInterval());
            cron = req.cron().trim();
            firstRun = ScheduleCalendar.next(expression, now, properties.zoneId());
            if (req.maxRuns() != null && req.maxRuns() < 1) {
                throw invalid("maxRuns must be at least 1");
            }
            if (req.endAt() != null && !req.endAt().isAfter(firstRun)) {
                throw invalid("endAt must be after the first run (" + firstRun + ")");
            }
        }
        String finalCron = cron;
        String hash = RequestHasher.sha256Hex(String.join("|", "SCHEDULE_CREATE", phone, amount.toPlainString(), currency,
                type.name(), String.valueOf(finalCron), String.valueOf(firstRun), String.valueOf(req.endAt()),
                String.valueOf(req.maxRuns()), String.valueOf(description)));

        return idempotencyService.execute(userId, key, hash, 201, () -> {
            if (!userQueryService.isActive(userId)) {
                throw new InvalidTransferException("Sender account is not active");
            }
            UUID receiverId = userQueryService.findActiveUserIdByPhone(phone)
                    .orElseThrow(() -> new InvalidTransferException("Receiver not found or not active"));
            if (receiverId.equals(userId)) {
                throw new InvalidTransferException("Cannot transfer to yourself");
            }
            // Parallel creates of this user wait here, so each one counts the others' committed rows.
            repository.lockQuota("sched-quota:" + userId);
            if (repository.countByUserIdAndStatusIn(userId, List.of(ScheduleStatus.ACTIVE, ScheduleStatus.PAUSED))
                    >= properties.maxActivePerUser()) {
                throw new BusinessException(ErrorCode.SCHEDULE_LIMIT_REACHED,
                        "At most " + properties.maxActivePerUser() + " active or paused scheduled transfers");
            }
            ScheduledTransfer s = repository.saveAndFlush(ScheduledTransfer.builder()
                    .userId(userId)
                    .sourceWalletId(walletService.getWalletId(userId, currency))
                    .destinationWalletId(walletService.getWalletId(receiverId, currency))
                    .amount(amount)
                    .currency(currency)
                    .scheduleType(type)
                    .cronExpression(finalCron)
                    .nextRunAt(firstRun)
                    .endAt(req.endAt())
                    .maxRuns(req.maxRuns())
                    .status(ScheduleStatus.ACTIVE)
                    .description(description)
                    .build());
            return ApiResponse.success("Scheduled transfer created", ScheduleView.of(s, phone));
        });
    }

    @Transactional(readOnly = true)
    public List<ScheduleView> list(UUID userId) {
        Map<UUID, String> phones = repository.receiverPhones(userId).stream()
                .collect(Collectors.toMap(ScheduledTransferRepository.Row::getId,
                        r -> Objects.requireNonNullElse(r.getReceiverPhone(), "")));
        return repository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(s -> ScheduleView.of(s, phones.get(s.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ScheduleView get(UUID userId, UUID id) {
        return list(userId).stream().filter(v -> v.id().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException("Scheduled transfer not found"));   // others' ids: 404 too
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse pause(UUID userId, UUID id, String key) {
        return change(userId, id, key, "PAUSE", s -> {
            require(s.getStatus() == ScheduleStatus.ACTIVE, "Only an ACTIVE schedule can be paused");
            s.setStatus(ScheduleStatus.PAUSED);
        });
    }

    /**
     * RECURRING restarts from the next FUTURE occurrence (no catch-up of what was missed while
     * paused). ONCE keeps its time: if that is already past, it runs at the next poll.
     */
    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse resume(UUID userId, UUID id, String key) {
        return change(userId, id, key, "RESUME", s -> {
            require(s.getStatus() == ScheduleStatus.PAUSED, "Only a PAUSED schedule can be resumed");
            s.setConsecutiveFailures(0);
            if (s.getScheduleType() == ScheduleType.RECURRING) {
                Instant next = ScheduleCalendar.next(ScheduleCalendar.parse(s.getCronExpression()), clock.instant(),
                        properties.zoneId());
                if (next == null || (s.getEndAt() != null && next.isAfter(s.getEndAt()))) {
                    s.setStatus(ScheduleStatus.COMPLETED);
                    return;
                }
                s.setNextRunAt(next);
            }
            s.setStatus(ScheduleStatus.ACTIVE);
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse cancel(UUID userId, UUID id, String key) {
        return change(userId, id, key, "CANCEL", s -> {
            require(s.getStatus() == ScheduleStatus.ACTIVE || s.getStatus() == ScheduleStatus.PAUSED,
                    "Only an ACTIVE or PAUSED schedule can be cancelled");
            s.setStatus(ScheduleStatus.CANCELLED);
        });
    }

    private IdempotentResponse change(UUID userId, UUID id, String key, String op,
                                      java.util.function.Consumer<ScheduledTransfer> mutation) {
        String hash = RequestHasher.sha256Hex(String.join("|", "SCHEDULE_" + op, id.toString()));
        return idempotencyService.execute(userId, key, hash, 200, () -> {
            ScheduledTransfer s = repository.findOwnedForUpdate(id, userId)   // waits for a run in progress
                    .orElseThrow(() -> new NotFoundException("Scheduled transfer not found"));
            mutation.accept(s);
            repository.flush();
            return ApiResponse.success("Scheduled transfer " + s.getStatus().name().toLowerCase(), view(userId, s));
        });
    }

    private ScheduleView view(UUID userId, ScheduledTransfer s) {
        String phone = repository.receiverPhones(userId).stream().filter(r -> r.getId().equals(s.getId()))
                .map(ScheduledTransferRepository.Row::getReceiverPhone).findFirst().orElse(null);
        return ScheduleView.of(s, phone);
    }

    private static void require(boolean condition, String detail) {
        if (!condition) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, detail);
        }
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, detail);
    }
}

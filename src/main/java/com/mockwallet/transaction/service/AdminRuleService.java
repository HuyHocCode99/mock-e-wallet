package com.mockwallet.transaction.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.audit.AdminAuditService;
import com.mockwallet.infrastructure.audit.AuditActions;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.transaction.dto.FeeRuleRequest;
import com.mockwallet.transaction.dto.FeeRuleView;
import com.mockwallet.transaction.dto.LimitRuleRequest;
import com.mockwallet.transaction.dto.LimitRuleView;
import com.mockwallet.transaction.entity.FeeRule;
import com.mockwallet.transaction.entity.FeeType;
import com.mockwallet.transaction.entity.LimitRule;
import com.mockwallet.transaction.entity.LimitType;
import com.mockwallet.transaction.repository.FeeRuleRepository;
import com.mockwallet.transaction.repository.LimitRuleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Admin view/edit of fee and limit rules. Validation mirrors the CHECK constraints of V1 so the
 * admin gets a clear 400 instead of a constraint error. A changed rule applies to transactions
 * that read the rules after the change commits (rules are read without locks).
 */
@Service
@RequiredArgsConstructor
public class AdminRuleService {

    private static final BigDecimal ONE = BigDecimal.ONE;

    private final FeeRuleRepository feeRules;
    private final LimitRuleRepository limitRules;
    private final UserQueryService userQueryService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AdminAuditService audit;

    // ------------------------------------------------------------------ fee rules

    @Transactional(readOnly = true)
    public List<FeeRuleView> listFeeRules() {
        return feeRules.findAllByOrderByTransactionTypeAscMinAmountAscEffectiveFromDesc().stream().map(FeeRuleView::of).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse createFeeRule(UUID adminId, FeeRuleRequest req, String key) {
        return execute(adminId, key, "FEE_RULE_CREATE", req, 201, () -> {
            FeeRule rule = new FeeRule();
            apply(rule, req);
            FeeRuleView view = FeeRuleView.of(feeRules.saveAndFlush(rule));
            audit.record(adminId, AuditActions.FEE_RULE_CREATE, AuditActions.TARGET_FEE_RULE, view.id(), null,
                    Map.of("after", view));
            return ApiResponse.success("Fee rule created", view);
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse updateFeeRule(UUID adminId, UUID id, FeeRuleRequest req, String key) {
        return execute(adminId, key, "FEE_RULE_UPDATE|" + id, req, 200, () -> {
            FeeRule rule = feeRules.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Fee rule not found"));
            FeeRuleView before = FeeRuleView.of(rule);
            apply(rule, req);
            FeeRuleView after = FeeRuleView.of(feeRules.saveAndFlush(rule));
            audit.record(adminId, AuditActions.FEE_RULE_UPDATE, AuditActions.TARGET_FEE_RULE, id, null,
                    Map.of("before", before, "after", after));
            return ApiResponse.success("Fee rule updated", after);
        });
    }

    private void apply(FeeRule rule, FeeRuleRequest req) {
        BigDecimal flat = money(req.flatAmount(), "flatAmount", BigDecimal.ZERO);
        BigDecimal rate = req.percentRate() == null ? BigDecimal.ZERO : req.percentRate();
        if (rate.signum() < 0 || rate.compareTo(ONE) > 0 || rate.stripTrailingZeros().scale() > 6) {
            throw invalid("percentRate must be between 0 and 1 with at most 6 decimals (0.001 = 0.1%)");
        }
        BigDecimal minAmount = money(req.minAmount(), "minAmount", BigDecimal.ZERO);
        BigDecimal maxAmount = money(req.maxAmount(), "maxAmount", null);
        BigDecimal minFee = money(req.minFee(), "minFee", BigDecimal.ZERO);
        BigDecimal maxFee = money(req.maxFee(), "maxFee", null);
        if (maxAmount != null && maxAmount.compareTo(minAmount) <= 0) {
            throw invalid("maxAmount must be greater than minAmount");
        }
        if (maxFee != null && maxFee.compareTo(minFee) < 0) {
            throw invalid("maxFee must be >= minFee");
        }
        Instant from = req.effectiveFrom() != null ? req.effectiveFrom()
                : rule.getEffectiveFrom() != null ? rule.getEffectiveFrom() : clock.instant();
        if (req.effectiveTo() != null && !req.effectiveTo().isAfter(from)) {
            throw invalid("effectiveTo must be after effectiveFrom");
        }
        rule.setTransactionType(req.transactionType());
        rule.setCurrency(req.currency() == null ? "VND" : req.currency());
        rule.setFeeType(FeeType.valueOf(req.feeType()));
        rule.setFlatAmount(flat);
        rule.setPercentRate(rate);
        rule.setMinAmount(minAmount);
        rule.setMaxAmount(maxAmount);
        rule.setMinFee(minFee);
        rule.setMaxFee(maxFee);
        rule.setActive(req.active() == null || req.active());
        rule.setEffectiveFrom(from);
        rule.setEffectiveTo(req.effectiveTo());
    }

    // ------------------------------------------------------------------ limit rules

    @Transactional(readOnly = true)
    public List<LimitRuleView> listLimitRules(UUID userId) {
        return limitRules.findForAdmin(userId).stream().map(LimitRuleView::of).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse createLimitRule(UUID adminId, LimitRuleRequest req, String key) {
        return execute(adminId, key, "LIMIT_RULE_CREATE", req, 201, () -> {
            if (req.userId() != null && userQueryService.findPhone(req.userId()).isEmpty()) {
                throw new NotFoundException("User not found");
            }
            LimitRule rule = LimitRule.builder().userId(req.userId()).build();
            apply(rule, req, null);
            LimitRuleView view = LimitRuleView.of(limitRules.saveAndFlush(rule));
            audit.record(adminId, AuditActions.LIMIT_RULE_CREATE, AuditActions.TARGET_LIMIT_RULE, view.id(), null,
                    Map.of("after", view));
            return ApiResponse.success("Limit rule created", view);
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public IdempotentResponse updateLimitRule(UUID adminId, UUID id, LimitRuleRequest req, String key) {
        return execute(adminId, key, "LIMIT_RULE_UPDATE|" + id, req, 200, () -> {
            LimitRule rule = limitRules.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Limit rule not found"));
            if (req.userId() != null && !req.userId().equals(rule.getUserId())) {
                throw invalid("userId of a limit rule cannot be changed (create a new rule instead)");
            }
            LimitRuleView before = LimitRuleView.of(rule);
            apply(rule, req, id);
            LimitRuleView after = LimitRuleView.of(limitRules.saveAndFlush(rule));
            audit.record(adminId, AuditActions.LIMIT_RULE_UPDATE, AuditActions.TARGET_LIMIT_RULE, id, null,
                    Map.of("before", before, "after", after));
            return ApiResponse.success("Limit rule updated", after);
        });
    }

    private void apply(LimitRule rule, LimitRuleRequest req, UUID excludeId) {
        BigDecimal maxAmount = money(req.maxAmount(), "maxAmount", null);
        if (maxAmount == null || maxAmount.signum() <= 0) {
            throw invalid("maxAmount must be greater than 0");
        }
        if (req.maxCount() != null && req.maxCount() <= 0) {
            throw invalid("maxCount must be greater than 0 (or omitted for no count limit)");
        }
        String currency = req.currency() == null ? "VND" : req.currency();
        LimitType limitType = LimitType.valueOf(req.limitType());
        boolean active = req.active() == null || req.active();
        // One ACTIVE rule per slot (uq_limit_default / uq_limit_user): a clear 409 instead of a constraint error.
        if (active && limitRules.activeSlotTaken(rule.getUserId(), req.transactionType(), limitType, currency, excludeId)) {
            throw new BusinessException(ErrorCode.DATA_CONFLICT,
                    "An active rule already exists for this user/default, transaction type, limit type and currency");
        }
        rule.setTransactionType(req.transactionType());
        rule.setLimitType(limitType);
        rule.setCurrency(currency);
        rule.setMaxAmount(maxAmount);
        rule.setMaxCount(req.maxCount());
        rule.setActive(active);
    }

    // ------------------------------------------------------------------ helpers

    private IdempotentResponse execute(UUID adminId, String key, String op, Object request, int status,
                                       Supplier<Object> action) {
        String body;
        try {
            body = objectMapper.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return idempotencyService.execute(adminId, key, RequestHasher.sha256Hex(op + "|" + body), status, action);
    }

    private static BigDecimal money(BigDecimal value, String field, BigDecimal defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value.signum() < 0 || value.stripTrailingZeros().scale() > FeeCalculator.MONEY_SCALE
                || value.precision() - value.scale() > 15) {
            throw invalid(field + " must be >= 0 with at most 15 digits and 4 decimals");
        }
        return value.setScale(FeeCalculator.MONEY_SCALE, FeeCalculator.ROUNDING);
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, detail);
    }
}

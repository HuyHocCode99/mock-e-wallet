package com.mockwallet.transaction.controller;

import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.dto.FeeQuoteResponse;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.service.FeeCalculator;
import com.mockwallet.transaction.service.FeeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;

/**
 * "How much will this cost?" before the user confirms. Read-only: no wallet is locked, nothing is
 * reserved. The transfer itself recomputes the fee, so a rule changed in between wins there.
 */
@RestController
@RequestMapping("/api/v1/fees")
@RequiredArgsConstructor
public class FeeQuoteController {

    private static final Set<String> TYPES = Set.of("TRANSFER", "CASH_IN", "CASH_OUT");

    private final FeeService feeService;

    @GetMapping("/quote")
    public ResponseEntity<ApiResponse<FeeQuoteResponse>> quote(@RequestParam(defaultValue = "TRANSFER") String type,
                                                               @RequestParam BigDecimal amount,
                                                               @RequestParam(defaultValue = "VND") String currency) {
        String t = type.trim().toUpperCase(Locale.ROOT);
        String c = currency.trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(t) || !c.matches("[A-Z]{3}")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "type must be TRANSFER, CASH_IN or CASH_OUT");
        }
        if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > FeeCalculator.MONEY_SCALE
                || amount.precision() - amount.scale() > 15) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "amount must be > 0 with at most 4 decimals");
        }
        BigDecimal a = amount.setScale(FeeCalculator.MONEY_SCALE, FeeCalculator.ROUNDING);
        BigDecimal fee = feeService.quote(TransactionType.valueOf(t), c, a).fee();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(new FeeQuoteResponse(t, c, a, fee, a.add(fee))));
    }
}

package com.mockwallet.transaction.service;

import com.mockwallet.transaction.entity.FeeRule;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.FeeRuleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;

/** Loads the candidate rules and lets {@link FeeCalculator} decide. Reads only, never locks. */
@Service
@RequiredArgsConstructor
public class FeeService {

    private final FeeRuleRepository repository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public FeeCalculator.Quote quote(TransactionType type, String currency, BigDecimal amount) {
        return quote(type, currency, amount, clock.instant());
    }

    @Transactional(readOnly = true)
    public FeeCalculator.Quote quote(TransactionType type, String currency, BigDecimal amount, Instant at) {
        return FeeCalculator.quote(repository.findActive(type.name(), currency).stream().map(FeeService::toRule).toList(),
                type.name(), currency, amount, at);
    }

    static FeeCalculator.Rule toRule(FeeRule r) {
        return new FeeCalculator.Rule(r.getId(), r.getTransactionType(), r.getCurrency(), r.getFeeType(), r.getFlatAmount(),
                r.getPercentRate(), r.getMinAmount(), r.getMaxAmount(), r.getMinFee(), r.getMaxFee(), r.isActive(),
                r.getEffectiveFrom(), r.getEffectiveTo());
    }
}

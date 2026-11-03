package com.mockwallet.transaction.service;

import com.mockwallet.transaction.entity.FeeType;
import com.mockwallet.transaction.entity.LimitRule;
import com.mockwallet.transaction.entity.LimitType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Pure unit tests: no Spring, no database. */
class FeeCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-11-03T10:00:00Z");
    private static final Instant LAST_YEAR = Instant.parse("2025-01-01T00:00:00Z");

    private static FeeCalculator.Rule rule(FeeType type, String flat, String rate, String minAmount, String maxAmount,
                                           String minFee, String maxFee) {
        return new FeeCalculator.Rule(UUID.randomUUID(), "TRANSFER", "VND", type, bd(flat), bd(rate), bd(minAmount),
                maxAmount == null ? null : bd(maxAmount), bd(minFee), maxFee == null ? null : bd(maxFee), true, LAST_YEAR, null);
    }

    private static BigDecimal fee(List<FeeCalculator.Rule> rules, String amount) {
        return FeeCalculator.quote(rules, "TRANSFER", "VND", bd(amount), NOW).fee();
    }

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    // ------------------------------------------------------------------ the three types

    @Test
    void flatFeeIgnoresTheAmount() {
        List<FeeCalculator.Rule> r = List.of(rule(FeeType.FLAT, "1100", "0", "0", null, "0", null));
        assertThat(fee(r, "1")).isEqualByComparingTo("1100");
        assertThat(fee(r, "99999999")).isEqualByComparingTo("1100");
    }

    @Test
    void percentFeeIsAmountTimesRate() {
        List<FeeCalculator.Rule> r = List.of(rule(FeeType.PERCENT, "0", "0.001", "0", null, "0", null));
        assertThat(fee(r, "25000000")).isEqualByComparingTo("25000");
        assertThat(fee(r, "1234.5678")).isEqualByComparingTo("1.2346");   // 1.2345678 -> HALF_UP at scale 4
    }

    @Test
    void flatPlusPercentAddsBoth() {
        List<FeeCalculator.Rule> r = List.of(rule(FeeType.FLAT_PLUS_PERCENT, "1000", "0.0005", "0", null, "0", null));
        assertThat(fee(r, "5000000")).isEqualByComparingTo("3500");   // 1000 + 2500
    }

    // ------------------------------------------------------------------ min / max fee

    @Test
    void minFeeIsAFloorAndMaxFeeACap() {
        List<FeeCalculator.Rule> r = List.of(rule(FeeType.PERCENT, "0", "0.001", "0", null, "10000", "30000"));
        assertThat(fee(r, "1000000")).isEqualByComparingTo("10000");    // 1,000 -> floor
        assertThat(fee(r, "10000000")).isEqualByComparingTo("10000");   // exactly the floor
        assertThat(fee(r, "25000000")).isEqualByComparingTo("25000");   // between
        assertThat(fee(r, "30000000")).isEqualByComparingTo("30000");   // exactly the cap
        assertThat(fee(r, "30000001")).isEqualByComparingTo("30000");   // 30,000.001 -> cap
        assertThat(fee(r, "900000000")).isEqualByComparingTo("30000");
    }

    // ------------------------------------------------------------------ rule selection

    @Test
    void amountBandIsInclusiveBelowAndExclusiveAbove() {
        List<FeeCalculator.Rule> r = List.of(rule(FeeType.FLAT, "500", "0", "1000", "2000", "0", null));
        assertThat(fee(r, "999.9999")).isZero();
        assertThat(fee(r, "1000")).isEqualByComparingTo("500");
        assertThat(fee(r, "1999.9999")).isEqualByComparingTo("500");
        assertThat(fee(r, "2000")).isZero();
    }

    @Test
    void theMostSpecificBandWins() {
        FeeCalculator.Rule everything = rule(FeeType.FLAT, "100", "0", "0", null, "0", null);
        FeeCalculator.Rule big = rule(FeeType.FLAT, "900", "0", "10000000", null, "0", null);
        assertThat(fee(List.of(everything, big), "500")).isEqualByComparingTo("100");
        assertThat(fee(List.of(everything, big), "10000000")).isEqualByComparingTo("900");
    }

    @Test
    void effectiveWindowIsInclusiveFromAndExclusiveTo() {
        FeeCalculator.Rule old = new FeeCalculator.Rule(UUID.randomUUID(), "TRANSFER", "VND", FeeType.FLAT, bd("100"),
                BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, null, true, LAST_YEAR, NOW);       // ends at NOW
        FeeCalculator.Rule current = new FeeCalculator.Rule(UUID.randomUUID(), "TRANSFER", "VND", FeeType.FLAT, bd("200"),
                BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, null, true, NOW, null);            // starts at NOW
        List<FeeCalculator.Rule> rules = List.of(old, current);

        assertThat(FeeCalculator.quote(rules, "TRANSFER", "VND", bd("1"), NOW.minusMillis(1)).fee()).isEqualByComparingTo("100");
        assertThat(FeeCalculator.quote(rules, "TRANSFER", "VND", bd("1"), NOW).fee()).isEqualByComparingTo("200");
        // Not yet in force -> no fee
        assertThat(FeeCalculator.quote(List.of(current), "TRANSFER", "VND", bd("1"), NOW.minusSeconds(1))).isEqualTo(FeeCalculator.Quote.NONE);
    }

    @Test
    void inactiveOtherTypeOrOtherCurrencyRulesAreIgnored() {
        FeeCalculator.Rule inactive = new FeeCalculator.Rule(UUID.randomUUID(), "TRANSFER", "VND", FeeType.FLAT, bd("1"),
                BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, null, false, LAST_YEAR, null);
        FeeCalculator.Rule cashOut = new FeeCalculator.Rule(UUID.randomUUID(), "CASH_OUT", "VND", FeeType.FLAT, bd("2"),
                BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, null, true, LAST_YEAR, null);
        FeeCalculator.Rule usd = new FeeCalculator.Rule(UUID.randomUUID(), "TRANSFER", "USD", FeeType.FLAT, bd("3"),
                BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, null, true, LAST_YEAR, null);
        FeeCalculator.Quote q = FeeCalculator.quote(List.of(inactive, cashOut, usd), "TRANSFER", "VND", bd("10"), NOW);
        assertThat(q).isEqualTo(FeeCalculator.Quote.NONE);
        assertThat(q.hasFee()).isFalse();
        assertThat(q.fee().scale()).isEqualTo(4);
    }

    // ------------------------------------------------------------------ rounding

    @Test
    void roundsHalfUpToScale4() {
        // 1 x 0.00005 = 0.00005: HALF_UP -> 0.0001 (HALF_EVEN would give 0.0000: last kept digit 0 is even)
        List<FeeCalculator.Rule> r = List.of(rule(FeeType.PERCENT, "0", "0.00005", "0", null, "0", null));
        assertThat(fee(r, "1")).isEqualByComparingTo("0.0001");
        assertThat(new BigDecimal("0.00005").setScale(4, RoundingMode.HALF_EVEN)).isEqualByComparingTo("0");
        assertThat(fee(r, "1").scale()).isEqualTo(4);
        // 12,345,678 x 0.0005 = 6172.8390 exactly
        assertThat(fee(List.of(rule(FeeType.PERCENT, "0", "0.0005", "0", null, "0", null)), "12345678")).isEqualByComparingTo("6172.839");
    }

    @Test
    void seededDefaultsBehaveAsDocumented() {
        // V3: TRANSFER 0.1% from 10M, min 10,000, max 30,000
        List<FeeCalculator.Rule> transfer = List.of(rule(FeeType.PERCENT, "0", "0.001", "10000000", null, "10000", "30000"));
        assertThat(fee(transfer, "9999999.9999")).isZero();
        assertThat(fee(transfer, "10000000")).isEqualByComparingTo("10000");
        assertThat(fee(transfer, "50000000")).isEqualByComparingTo("30000");
        // V3: CASH_OUT 1,000 + 0.05% from 1M, min 2,000, max 15,000
        List<FeeCalculator.Rule> cashOut = List.of(new FeeCalculator.Rule(UUID.randomUUID(), "TRANSFER", "VND",
                FeeType.FLAT_PLUS_PERCENT, bd("1000"), bd("0.0005"), bd("1000000"), null, bd("2000"), bd("15000"),
                true, LAST_YEAR, null));
        assertThat(fee(cashOut, "1000000")).isEqualByComparingTo("2000");     // 1,500 -> floor
        assertThat(fee(cashOut, "5000000")).isEqualByComparingTo("3500");
        assertThat(fee(cashOut, "100000000")).isEqualByComparingTo("15000");  // 51,000 -> cap
    }

    // ------------------------------------------------------------------ limit windows and overrides (LimitService, pure parts)

    @Test
    void dailyAndMonthlyWindowsFollowVietnamTime() {
        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        // 2026-11-03T17:30Z = 00:30 on 4 November in Vietnam: already "tomorrow"
        LimitService.Window day = LimitService.window(LimitType.DAILY, Instant.parse("2026-11-03T17:30:00Z"), vn);
        assertThat(day.from()).isEqualTo(Instant.parse("2026-11-03T17:00:00Z"));
        assertThat(day.to()).isEqualTo(Instant.parse("2026-11-04T17:00:00Z"));

        LimitService.Window month = LimitService.window(LimitType.MONTHLY, Instant.parse("2026-11-30T18:00:00Z"), vn);
        assertThat(month.from()).isEqualTo(Instant.parse("2026-11-30T17:00:00Z"));   // 1 December 00:00 VN
        assertThat(month.to()).isEqualTo(Instant.parse("2026-12-31T17:00:00Z"));
    }

    @Test
    void aUserRuleOverridesTheDefaultOfTheSameSlotOnly() {
        UUID user = UUID.randomUUID();
        LimitRule defaultDaily = limit(null, "TRANSFER", LimitType.DAILY, "200000000");
        LimitRule userDaily = limit(user, "TRANSFER", LimitType.DAILY, "5000000");
        LimitRule defaultPerTx = limit(null, "TRANSFER", LimitType.PER_TRANSACTION, "50000000");
        LimitRule defaultMonthlyAll = limit(null, "ALL", LimitType.MONTHLY, "2000000000");

        List<LimitRule> effective = LimitService.effective(List.of(userDaily, defaultDaily, defaultPerTx, defaultMonthlyAll));

        assertThat(effective).containsExactly(defaultPerTx, userDaily, defaultMonthlyAll);
    }

    private static LimitRule limit(UUID userId, String type, LimitType limitType, String max) {
        return LimitRule.builder().id(UUID.randomUUID()).userId(userId).transactionType(type).limitType(limitType)
                .currency("VND").maxAmount(bd(max)).active(true).build();
    }
}

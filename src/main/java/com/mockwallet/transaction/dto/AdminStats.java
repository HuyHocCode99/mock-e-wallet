package com.mockwallet.transaction.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * One consistent snapshot (snapshotAt). Days follow {@code zone}.
 * volume = SUM(amount) of COMPLETED TRANSFER/CASH_IN/CASH_OUT (reversed and REVERSAL rows excluded).
 * ledger = SUM of every ledger line per direction; double entry means totalDebit = totalCredit.
 */
public record AdminStats(Instant snapshotAt, String zone, LocalDate fromDate, LocalDate toDate,
                         Users users, Wallets wallets, Ledger ledger, List<TypeStatusCount> transactions, List<Daily> daily) {

    public record Users(long total, Map<String, Long> byStatus) {
    }

    public record Wallets(long userWallets, long frozenWallets,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalUserBalance,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal systemCashBalance,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal systemFeeBalance,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal sumOfAllWallets) {
    }

    public record Ledger(@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalDebit,
                         @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalCredit) {
    }

    public record TypeStatusCount(String type, String status, long count,
                                  @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount) {
    }

    public record Daily(LocalDate day, long transactionCount,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal completedVolume) {
    }
}

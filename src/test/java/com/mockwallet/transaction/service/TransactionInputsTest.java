package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.exception.InvalidTransferException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One set of input rules, two error codes: transfers keep INVALID_TRANSFER, the rest VALIDATION_ERROR. */
class TransactionInputsTest {

    @Test
    void amountsAreScaledToFourDecimalsAndBoundedByNumeric19_4() {
        assertThat(TransactionInputs.REQUEST.amount(new BigDecimal("150000"))).isEqualByComparingTo("150000")
                .extracting(BigDecimal::scale).isEqualTo(4);
        assertThat(TransactionInputs.REQUEST.amount(new BigDecimal("0.0001")).toPlainString()).isEqualTo("0.0001");
        for (String bad : new String[] {"0", "-1", "0.00001", "1000000000000000"}) {
            assertThatThrownBy(() -> TransactionInputs.REQUEST.amount(new BigDecimal(bad))).as(bad)
                    .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.VALIDATION_ERROR);
        }
        assertThatThrownBy(() -> TransactionInputs.REQUEST.amount(null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void theTransferPresetRaisesInvalidTransfer() {
        assertThatThrownBy(() -> TransactionInputs.TRANSFER.amount(new BigDecimal("1000000000000000")))
                .isInstanceOf(InvalidTransferException.class).hasMessageContaining("too large");
        assertThatThrownBy(() -> TransactionInputs.TRANSFER.phone(" "))
                .isInstanceOf(InvalidTransferException.class);
    }

    @Test
    void currenciesPhonesKeysAndDescriptions() {
        assertThat(TransactionInputs.REQUEST.currency(" vnd ")).isEqualTo("VND");
        assertThatThrownBy(() -> TransactionInputs.REQUEST.currency("VN")).isInstanceOf(BusinessException.class);
        assertThat(TransactionInputs.TRANSFER.phone("+84912345678")).isEqualTo(TransactionInputs.TRANSFER.phone("0912345678"));
        assertThat(TransactionInputs.REQUEST.clientKey("k-1")).isEqualTo("k-1");
        assertThatThrownBy(() -> TransactionInputs.REQUEST.clientKey("")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> TransactionInputs.REQUEST.clientKey("x".repeat(129))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> TransactionInputs.REQUEST.clientKey("sched:abc:1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sched:");
        assertThat(TransactionInputs.REQUEST.description(null)).isNull();
        assertThatThrownBy(() -> TransactionInputs.REQUEST.description("d".repeat(256))).isInstanceOf(BusinessException.class);
    }
}

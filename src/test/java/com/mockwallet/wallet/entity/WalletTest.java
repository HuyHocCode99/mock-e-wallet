package com.mockwallet.wallet.entity;

import com.mockwallet.wallet.exception.InsufficientFundsException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.*;

class WalletTest {

    private static Wallet userWallet() {
        return Wallet.builder().walletType(WalletType.USER).build();
    }

    @Test
    void newWalletStartsAtZero() {
        assertThat(userWallet().getBalance()).isEqualByComparingTo("0");
    }

    @Test
    void creditThenDebitToExactlyZero() {
        Wallet w = userWallet();
        w.credit(new BigDecimal("100.5000"));
        w.debit(new BigDecimal("100.5"));
        assertThat(w.getBalance()).isEqualByComparingTo("0");
    }

    @Test
    void userWalletCannotGoNegative() {
        Wallet w = userWallet();
        w.credit(new BigDecimal("10"));
        assertThatThrownBy(() -> w.debit(new BigDecimal("10.0001")))
                .isInstanceOf(InsufficientFundsException.class);
        assertThat(w.getBalance()).isEqualByComparingTo("10");
    }

    @Test
    void systemWalletMayGoNegative() {
        Wallet w = Wallet.builder().walletType(WalletType.SYSTEM).systemCode("SYSTEM_CASH").build();
        w.debit(new BigDecimal("500"));
        assertThat(w.getBalance()).isEqualByComparingTo("-500");
    }

    @Test
    void rejectsZeroNegativeAndNullAmounts() {
        Wallet w = userWallet();
        assertThatThrownBy(() -> w.credit(BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> w.credit(new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> w.debit(BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> w.debit(null)).isInstanceOf(NullPointerException.class);
    }
}

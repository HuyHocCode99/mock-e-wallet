package com.mockwallet.transaction.service;

import com.mockwallet.auth.otp.OtpPurpose;
import com.mockwallet.auth.otp.OtpVerifier;
import com.mockwallet.auth.service.PinVerifier;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.CashResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/**
 * Same pattern as TransferFacade: no @Transactional; PIN (BCrypt) and, for large withdrawals, the
 * OTP (Redis) are checked before the money transaction opens.
 */
@Service
@RequiredArgsConstructor
public class CashFacade {

    private final PinVerifier pinVerifier;
    private final OtpVerifier otpVerifier;
    private final CashService cashService;

    public CashResult cashIn(CashCommand command) {
        assertNoTransaction();
        return cashService.cashIn(command);
    }

    public CashResult cashOut(CashCommand command, String pin) {
        return cashOut(command, pin, null);
    }

    /** PIN always; above app.otp.cash-out-threshold an OTP too (PIN first, so a wrong PIN never burns the OTP). */
    public CashResult cashOut(CashCommand command, String pin, String otp) {
        assertNoTransaction();
        boolean needsOtp = otpVerifier.cashOutRequiresOtp(command.amount());
        if (needsOtp && (otp == null || otp.isBlank())) {
            throw new BusinessException(ErrorCode.OTP_REQUIRED); // before spending a BCrypt round on the PIN
        }
        pinVerifier.verify(command.userId(), pin);
        if (needsOtp) {
            otpVerifier.verifyAndConsume(command.userId(), OtpPurpose.CASH_OUT,
                    OtpVerifier.cashOutContext(command.amount()), otp, command.idempotencyKey());
        }
        return cashService.cashOut(command);
    }

    private static void assertNoTransaction() {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "CashFacade must not run inside a transaction");
    }
}

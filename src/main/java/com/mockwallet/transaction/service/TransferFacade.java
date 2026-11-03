package com.mockwallet.transaction.service;

import com.mockwallet.auth.otp.OtpPurpose;
import com.mockwallet.auth.otp.OtpVerifier;
import com.mockwallet.auth.service.PinVerifier;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/**
 * Orchestrates a user-initiated transfer. Deliberately NOT @Transactional:
 * <ol>
 *   <li>PIN check: BCrypt (~50 ms CPU) with no DB connection held and no wallet row locked;</li>
 *   <li>above the OTP threshold: OTP check-and-consume in Redis (external I/O, also outside);</li>
 *   <li>then {@link TransferService#transferMoney}, which opens the (short) money transaction.</li>
 * </ol>
 * Scheduled transfers (Phase 4) call TransferService directly, without a PIN.
 * Do not add @Transactional here, and do not call this from inside a transaction.
 */
@Service
@RequiredArgsConstructor
public class TransferFacade {

    private final PinVerifier pinVerifier;
    private final OtpVerifier otpVerifier;
    private final TransferService transferService;

    /** Small transfers: PIN only. Above the threshold: PIN, then OTP. */
    public TransferResult transfer(TransferCommand command, String pin) {
        return transfer(command, pin, null);
    }

    public TransferResult transfer(TransferCommand command, String pin, String otp) {
        // Fail loudly instead of silently holding a connection (and later row locks) during BCrypt/Redis.
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "TransferFacade must not run inside a transaction");

        boolean needsOtp = otpVerifier.transferRequiresOtp(command.amount());
        if (needsOtp && (otp == null || otp.isBlank())) {
            throw new BusinessException(ErrorCode.OTP_REQUIRED); // before spending a BCrypt round on the PIN
        }
        pinVerifier.verify(command.senderUserId(), pin);   // PIN first: a wrong PIN must not burn the OTP
        if (needsOtp) {
            otpVerifier.verifyAndConsume(command.senderUserId(), OtpPurpose.TRANSFER,
                    OtpVerifier.transferContext(command.receiverPhone(), command.amount()),
                    otp, command.idempotencyKey());
        }
        return transferService.transferMoney(command);
    }
}

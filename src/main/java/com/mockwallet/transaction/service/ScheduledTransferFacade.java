package com.mockwallet.transaction.service;

import com.mockwallet.auth.otp.OtpPurpose;
import com.mockwallet.auth.otp.OtpVerifier;
import com.mockwallet.auth.service.PinVerifier;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.transaction.dto.CreateScheduleRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

import java.util.UUID;

/**
 * Creating a schedule = a STANDING authorization: the PIN (and, above the OTP threshold, the OTP)
 * is checked once here, and every later run executes without the user. Same order and same
 * reasons as TransferFacade: outside any transaction (BCrypt + Redis), PIN before OTP.
 */
@Service
@RequiredArgsConstructor
public class ScheduledTransferFacade {

    private final PinVerifier pinVerifier;
    private final OtpVerifier otpVerifier;
    private final ScheduledTransferService service;

    public IdempotentResponse create(UUID userId, CreateScheduleRequest req, String idempotencyKey) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "ScheduledTransferFacade must not run inside a transaction");
        boolean needsOtp = req.amount() != null && otpVerifier.transferRequiresOtp(req.amount());
        if (needsOtp && (req.otp() == null || req.otp().isBlank())) {
            throw new BusinessException(ErrorCode.OTP_REQUIRED);
        }
        pinVerifier.verify(userId, req.pin());
        if (needsOtp) {
            // Own purpose: a TRANSFER code (one payment) never authorizes a standing order.
            otpVerifier.verifyAndConsume(userId, OtpPurpose.SCHEDULE,
                    OtpVerifier.transferContext(PhoneNumbers.normalize(req.receiverPhone()), req.amount()),
                    req.otp(), idempotencyKey);
        }
        return service.create(userId, req, idempotencyKey);
    }
}

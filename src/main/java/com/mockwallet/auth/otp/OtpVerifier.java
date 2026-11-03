package com.mockwallet.auth.otp;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Module boundary used by the transaction module (TransferFacade). Never call inside @Transactional. */
public interface OtpVerifier {

    boolean transferRequiresOtp(BigDecimal amount);

    /**
     * Checks the code for (user, purpose, context) and consumes it atomically. consumerKey (the
     * X-Idempotency-Key) lets a retry of the SAME request pass again, so idempotent replay still works.
     */
    void verifyAndConsume(UUID userId, OtpPurpose purpose, String context, String code, String consumerKey);

    /** What a TRANSFER OTP is bound to: the receiver and the exact amount. */
    static String transferContext(String receiverPhone, BigDecimal amount) {
        if (receiverPhone == null || receiverPhone.isBlank() || amount == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "receiverPhone and amount are required for a TRANSFER OTP");
        }
        try {
            return PhoneNumbers.normalize(receiverPhone) + "|" + amount.setScale(4, RoundingMode.UNNECESSARY).toPlainString();
        } catch (ArithmeticException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "amount must have at most 4 decimals");
        }
    }
}

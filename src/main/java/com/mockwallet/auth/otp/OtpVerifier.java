package com.mockwallet.auth.otp;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/** Module boundary used by the transaction module (TransferFacade, CashFacade). Never call inside @Transactional. */
public interface OtpVerifier {

    boolean transferRequiresOtp(BigDecimal amount);

    /** Withdrawals above app.otp.cash-out-threshold need an OTP too: money leaves the system. */
    boolean cashOutRequiresOtp(BigDecimal amount);

    /**
     * Checks the code for (user, purpose, context) and consumes it atomically. consumerKey (the
     * X-Idempotency-Key) lets a retry of the SAME request (same key, same context) pass again, so
     * idempotent replay still works; the same key with another context is refused (OTP_ALREADY_USED).
     * Callers whose operations share a purpose but grant different authority pass distinct keys.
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

    /** What a CASH_OUT OTP is bound to: the exact amount (the destination is always the linked bank). */
    static String cashOutContext(BigDecimal amount) {
        if (amount == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "amount is required for a CASH_OUT OTP");
        }
        try {
            return "LINKED_BANK|" + amount.setScale(4, RoundingMode.UNNECESSARY).toPlainString();
        } catch (ArithmeticException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "amount must have at most 4 decimals");
        }
    }

    /** Context of an OTP request, by purpose. */
    static String context(OtpPurpose purpose, String receiverPhone, BigDecimal amount) {
        return switch (purpose) {
            case TRANSFER, SCHEDULE -> transferContext(receiverPhone, amount);
            case CASH_OUT -> cashOutContext(amount);
        };
    }
}

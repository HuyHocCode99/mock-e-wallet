package com.mockwallet.transaction.service;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.security.SecretKeys;
import com.mockwallet.transaction.dto.QrPayloadResponse;
import com.mockwallet.transaction.dto.QrVerifyResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Payment QR: "mockwallet:pay?v=1&to=<phone>[&amount=<a>][&note=<n>]&sig=<HMAC>".
 * <p>
 * The signature (HMAC-SHA256, key QR_SIGNING_KEY) proves the payload was issued by this server
 * and not modified. It does NOT make the content trusted for payments: POST /transfers never
 * receives the QR; amount/note are UI pre-fill only and the transfer is validated from scratch.
 * It also does not prove the receiver is who the payer thinks (anyone can get a valid QR for
 * their own account), so the app must show the receiver before confirming.
 * Static QRs (no amount) do not expire; dynamic ones have no expiry either (known limitation).
 */
@Service
public class PaymentQrService {

    static final String PREFIX = "mockwallet:pay?";
    static final int MAX_NOTE = 100;
    private static final java.util.regex.Pattern PHONE = java.util.regex.Pattern.compile(RegisterRequest.PHONE_REGEX);

    private final UserQueryService userQueryService;
    private final byte[] key;

    public PaymentQrService(UserQueryService userQueryService, @Value("${app.qr.signing-key:}") String signingKey) {
        this.userQueryService = userQueryService;
        this.key = SecretKeys.require(signingKey, "QR_SIGNING_KEY");
    }

    public QrPayloadResponse generate(UUID userId, BigDecimal amount, String note) {
        String phone = userQueryService.findPhone(userId).orElseThrow(() -> new NotFoundException("User not found"));
        String amt = amount == null ? null : normalizeAmount(amount);
        String n = note == null || note.isBlank() ? null : note.trim();
        if (n != null && n.length() > MAX_NOTE) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "note must be at most " + MAX_NOTE + " characters");
        }
        StringBuilder p = new StringBuilder(PREFIX).append("v=1&to=").append(enc(phone));
        if (amt != null) p.append("&amount=").append(amt);
        if (n != null) p.append("&note=").append(enc(n));
        p.append("&sig=").append(sign(phone, amt, n));
        return new QrPayloadResponse(p.toString(), phone, amt, n);
    }

    /** Throws QR_INVALID (400) unless the payload is well formed and its signature matches. */
    public QrVerifyResponse verify(String payload) {
        if (payload == null || payload.length() > 512 || !payload.startsWith(PREFIX)) {
            throw invalid();
        }
        Map<String, String> params = new HashMap<>();
        for (String pair : payload.substring(PREFIX.length()).split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) throw invalid();
            String name = pair.substring(0, eq);
            String value;
            try {
                value = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                throw invalid();
            }
            if (params.put(name, value) != null) throw invalid(); // duplicated parameter
        }
        String to = params.get("to");
        String amt = params.get("amount");
        String note = params.get("note");
        String sig = params.get("sig");
        if (!"1".equals(params.get("v")) || to == null || sig == null || !PHONE.matcher(to).matches()
                || params.keySet().stream().anyMatch(k -> !java.util.Set.of("v", "to", "amount", "note", "sig").contains(k))) {
            throw invalid();
        }
        if (amt != null) {
            try {
                if (!normalizeAmount(new BigDecimal(amt)).equals(amt)) throw invalid();
            } catch (NumberFormatException | BusinessException e) {
                throw invalid();
            }
        }
        if (!SecretKeys.constantTimeEquals(sign(to, amt, note), sig)) {
            throw invalid();
        }
        boolean active = userQueryService.findActiveUserIdByPhone(to).isPresent();
        return new QrVerifyResponse(to, PhoneNumbers.mask(to), amt, note, active);
    }

    /** Field order is fixed; note is last, so a "|" inside it cannot shift other fields. */
    private String sign(String to, String amount, String note) {
        String canonical = "v=1|to=" + to + "|amount=" + (amount == null ? "" : amount) + "|note=" + (note == null ? "" : note);
        return SecretKeys.hmacSha256(key, canonical);
    }

    private static String normalizeAmount(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 4) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "amount must be > 0 with at most 4 decimals");
        }
        BigDecimal scaled = amount.setScale(4, RoundingMode.UNNECESSARY);
        if (scaled.precision() - scaled.scale() > 15) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "amount is too large");
        }
        return scaled.toPlainString();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.QR_INVALID);
    }
}

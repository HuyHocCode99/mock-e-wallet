package com.mockwallet.infrastructure.common;

/** Shared by auth (register/login) and transaction (receiver lookup + request hash). */
public final class PhoneNumbers {

    /** Vietnamese mobile number, local (0...) or international (+84...) form. Shared by every module's DTOs. */
    public static final String REGEX = "^(\\+84|0)[35789]\\d{8}$";

    private PhoneNumbers() {
    }

    /** +84912345678 and 0912345678 are the same number: always use the 0-prefixed form. */
    public static String normalize(String phone) {
        String p = phone.trim();
        return p.startsWith("+84") ? "0" + p.substring(3) : p;
    }

    /** 0901234123 -> 090****123. Shows enough to recognize a contact, not enough to harvest numbers. */
    public static String mask(String phone) {
        if (phone == null) {
            return null;
        }
        String p = normalize(phone);
        if (p.length() < 7) {
            return "****";
        }
        return p.substring(0, 3) + "****" + p.substring(p.length() - 3);
    }
}

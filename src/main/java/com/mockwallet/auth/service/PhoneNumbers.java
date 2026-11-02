package com.mockwallet.auth.service;

final class PhoneNumbers {

    private PhoneNumbers() {
    }

    /** +84912345678 and 0912345678 are the same number: always use the 0-prefixed form. */
    static String normalize(String phone) {
        String p = phone.trim();
        return p.startsWith("+84") ? "0" + p.substring(3) : p;
    }
}

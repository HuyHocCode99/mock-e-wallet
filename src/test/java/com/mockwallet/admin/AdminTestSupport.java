package com.mockwallet.admin;

import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.security.JwtService;

import java.util.concurrent.ThreadLocalRandom;

final class AdminTestSupport {

    private AdminTestSupport() {
    }

    static RegisterResponse register(RegistrationService rs, String prefix, String name) {
        String phone = prefix + String.format("%08d", ThreadLocalRandom.current().nextLong(100_000_000L));
        return rs.register(new RegisterRequest(phone, "secret123", null, name));
    }

    static RegisterResponse withRole(RegisterResponse u, UserRole role, UserRepository users) {
        users.findById(u.userId()).orElseThrow().setRole(role);
        users.flush();
        return u;
    }

    static String bearer(JwtService jwt, RegisterResponse u, String role) {
        return "Bearer " + jwt.issue(u.userId(), role).token();
    }
}

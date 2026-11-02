package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.LoginRequest;
import com.mockwallet.auth.dto.LoginResponse;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Not @Transactional on purpose: the only DB access is one findByPhone (its own short
 * transaction). BCrypt (~53 ms) then runs WITHOUT holding a pooled DB connection.
 */
@Service
public class LoginService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    /** Hash of a random secret, same cost as real hashes: compared when the phone is unknown. */
    private final String dummyHash;

    public LoginService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    public LoginResponse login(LoginRequest request) {
        Optional<User> found = userRepository.findByPhone(PhoneNumbers.normalize(request.phone()));

        // Always run exactly one BCrypt comparison, so "unknown phone" and "wrong password"
        // take the same time and return the same error: no account enumeration.
        String hash = found.map(User::getPasswordHash).orElse(dummyHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
        if (found.isEmpty() || !passwordMatches) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        // Status is revealed only to someone who already proved the password.
        User user = found.get();
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }

        JwtService.IssuedToken token = jwtService.issue(user.getId(), user.getRole().name());
        long expiresIn = Duration.between(Instant.now(), token.expiresAt()).toSeconds();
        return new LoginResponse(token.token(), "Bearer", expiresIn, token.expiresAt());
    }
}

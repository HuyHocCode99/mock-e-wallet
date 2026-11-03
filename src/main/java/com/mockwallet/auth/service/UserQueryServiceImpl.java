package com.mockwallet.auth.service;

import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class UserQueryServiceImpl implements UserQueryService {

    private final UserRepository userRepository;

    @Override
    public Optional<UUID> findActiveUserIdByPhone(String phone) {
        return userRepository.findByPhone(PhoneNumbers.normalize(phone))
                .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .map(User::getId);
    }

    @Override
    public boolean isActive(UUID userId) {
        return userRepository.findById(userId)
                .map(u -> u.getStatus() == UserStatus.ACTIVE)
                .orElse(false);
    }

    @Override
    public boolean isActiveAdmin(UUID userId) {
        return userRepository.findById(userId)
                .map(u -> u.getStatus() == UserStatus.ACTIVE && u.getRole() == UserRole.ADMIN)
                .orElse(false);
    }

    @Override
    public boolean isActiveMerchant(UUID userId) {
        return userRepository.findById(userId)
                .map(u -> u.getStatus() == UserStatus.ACTIVE && u.getRole() == UserRole.MERCHANT)
                .orElse(false);
    }

    @Override
    public Optional<String> findPhone(UUID userId) {
        return userRepository.findById(userId).map(User::getPhone);
    }
}

package com.mockwallet.auth.service;

import java.util.Optional;
import java.util.UUID;

/** Read-only view of users for other modules. Exposes ids only, never the User entity. */
public interface UserQueryService {

    /** Id of the user with this phone, only if the account is ACTIVE. */
    Optional<UUID> findActiveUserIdByPhone(String phone);

    /** False if the user does not exist or is LOCKED/CLOSED. */
    boolean isActive(UUID userId);

    /** True only if the user exists, is ACTIVE and has role ADMIN in the database (not just in the JWT). */
    boolean isActiveAdmin(UUID userId);
}

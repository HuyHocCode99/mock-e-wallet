package com.mockwallet.auth.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code @DynamicUpdate}: an UPDATE writes only the columns that changed. Without it Hibernate
 * rewrote the whole row, so locking a user could silently restore an old pin_hash, and a PIN
 * change could restore status ACTIVE (Task 20, F1). Writers also lock the row (findByIdForUpdate)
 * or use a conditional UPDATE (PIN), so concurrent changes are serialized, not merged blindly.
 */
@Entity
@Table(name = "users")
@DynamicUpdate
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "phone", nullable = false, unique = true, length = 20)
    private String phone;

    @Column(name = "email", unique = true, length = 255)
    private String email;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "pin_hash", length = 100)
    private String pinHash;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20)
    private UserRole role = UserRole.USER;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private UserStatus status = UserStatus.ACTIVE;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /*
     * No Lombok @ToString on the entity, so User#toString is Object's default.
     * Lombok's @Builder would still generate UserBuilder#toString() listing every
     * field, including the hashes. Declaring it here stops Lombok from generating it.
     */
    public static class UserBuilder {
        @Override
        public String toString() {
            return "User.UserBuilder(phone=" + phone + ")";
        }
    }
}

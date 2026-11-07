-- =========================================================
-- V6: refresh tokens (45-day plan, day 8: "refresh token stored as a hash, logout revokes it")
-- =========================================================
-- The raw token (256 random bits, opaque, never a JWT) exists only in the client; the database
-- keeps SHA-256(token): a leaked table cannot be replayed. SHA-256 (not BCrypt) is enough for a
-- random 256-bit value and lets us look the token up by its hash.
--
-- Rotation: each refresh revokes the presented token (ROTATED, replaced_by = new id) and issues a
-- new one in the same family. A ROTATED token presented again (after a short grace period) means
-- it was copied: the whole family is revoked (REUSE), the thief and the owner must log in again.
CREATE TABLE refresh_tokens (
    id            UUID         PRIMARY KEY,
    user_id       UUID         NOT NULL,
    family_id     UUID         NOT NULL,
    token_hash    VARCHAR(64)  NOT NULL,
    expires_at    TIMESTAMPTZ  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    revoked_at    TIMESTAMPTZ,
    revoke_reason VARCHAR(20),
    replaced_by   UUID,
    CONSTRAINT fk_refresh_user          FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uq_refresh_token_hash    UNIQUE (token_hash),
    CONSTRAINT ck_refresh_revoked_pair  CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL)),
    CONSTRAINT ck_refresh_reason        CHECK (revoke_reason IN ('ROTATED', 'LOGOUT', 'LOGOUT_ALL', 'REUSE', 'ACCOUNT_LOCKED')),
    CONSTRAINT ck_refresh_expiry        CHECK (expires_at > created_at)
);
CREATE INDEX idx_refresh_user_active ON refresh_tokens (user_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_refresh_family      ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_expires     ON refresh_tokens (expires_at);

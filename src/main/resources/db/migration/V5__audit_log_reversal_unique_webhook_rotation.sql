-- =========================================================
-- V5: follow-ups of Tasks 10, 13 and 17
-- =========================================================

-- (1) Task 10: "a transaction is reversed at most once" was enforced only by the app (row lock on
-- the original + status check). The database now refuses a second REVERSAL row for the same
-- original too. Partial: non-REVERSAL rows (reversal_of_id NULL) are not indexed, as before.
CREATE UNIQUE INDEX uq_tx_reversal_of ON transactions (reversal_of_id) WHERE reversal_of_id IS NOT NULL;
DROP INDEX idx_tx_reversal_of;

-- (2) Task 13: who did what, when and why, for every admin write action. Written in the SAME
-- transaction as the action: the row exists if and only if the action committed.
-- Append-only like ledger_entries (no UPDATE / DELETE / TRUNCATE).
CREATE TABLE admin_audit_log (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_id    UUID         NOT NULL,
    action      VARCHAR(50)  NOT NULL,
    target_type VARCHAR(30)  NOT NULL,
    target_id   UUID,
    reason      VARCHAR(255),
    details     JSONB,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_audit_admin FOREIGN KEY (admin_id) REFERENCES users (id)
);
CREATE INDEX idx_audit_created ON admin_audit_log (created_at DESC, id DESC);
CREATE INDEX idx_audit_target  ON admin_audit_log (target_id, created_at DESC) WHERE target_id IS NOT NULL;
CREATE INDEX idx_audit_admin   ON admin_audit_log (admin_id, created_at DESC);

CREATE OR REPLACE FUNCTION fn_audit_immutable()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'admin_audit_log is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'integrity_constraint_violation';
END $$;

CREATE TRIGGER trg_audit_no_update_delete
    BEFORE UPDATE OR DELETE ON admin_audit_log
    FOR EACH ROW EXECUTE FUNCTION fn_audit_immutable();

CREATE TRIGGER trg_audit_no_truncate
    BEFORE TRUNCATE ON admin_audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION fn_audit_immutable();

-- (3) Task 17: secret rotation with a grace period. During the grace period deliveries carry a
-- second signature made with the previous secret (X-Signature-Previous), so the merchant can
-- switch secrets without rejecting anything. Same encryption as secret_encrypted (AAD = id).
ALTER TABLE webhook_endpoints
    ADD COLUMN previous_secret_encrypted  TEXT,
    ADD COLUMN previous_secret_expires_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_webhook_prev_secret
        CHECK ((previous_secret_encrypted IS NULL) = (previous_secret_expires_at IS NULL));

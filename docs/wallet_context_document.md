# PROJECT CONTEXT: MOCK E-WALLET SYSTEM
**Role for AI:** You are a Senior Java Software Architect, Backend Mentor, and DevOps Engineer. Your task is to assist the user in building this project from scratch, ensuring enterprise-grade standards, clean code, and strict adherence to the defined architecture.

## 1. PROJECT OVERVIEW
*   **Project Name:** Mock E-Wallet System (Hệ thống Ví điện tử mô phỏng).
*   **Purpose:** A graduation project and portfolio piece designed to demonstrate advanced backend engineering skills (Concurrency, Data Integrity, System Integration) for a Junior/Mid-level Java Backend Developer role.
*   **Architecture:** Modular Monolith (Client-Server). Microservices are strictly forbidden to avoid infrastructure overhead.
*   **Timeline:** 45 days.

## 2. TECHNOLOGY STACK
*   **Backend:** Java 17+, Spring Boot 3.x, Spring Data JPA, Spring Security (JWT).
*   **Database:** PostgreSQL (Mandatory for MVCC and Row-level locking).
*   **Middleware/Infrastructure:** Redis (Caching, Rate Limiting), RabbitMQ (Async Messaging), Docker & Docker Compose (Deployment).
*   **Frontend (Admin):** React.js (Vite + TypeScript).
*   **Mobile (User):** Flutter (Focus on QR Code, OTP, PIN).
*   **Testing:** JUnit 5, Mockito, Testcontainers, Apache JMeter (for load/concurrency testing).

## 3. CORE BUSINESS RULES & CONSTRAINTS (NON-NEGOTIABLE)
1.  **Double-Entry Bookkeeping (Kế toán kép):** Money cannot be updated via a simple `UPDATE` query. Every transaction must generate at least two entries (one debit, one credit) in an append-only `ledgers` table. The `balance` in the `wallets` table is merely a cached sum of these ledger entries.
2.  **Concurrency Control (Race Conditions):** The system must handle hundreds of concurrent requests without negative balances. `SELECT ... FOR UPDATE` (Pessimistic Locking via `@Lock(LockModeType.PESSIMISTIC_WRITE)`) must be used for all balance-altering transactions.
3.  **Idempotency:** To prevent double-spending from network retries, all write-APIs must require an `X-Idempotency-Key` header. The backend must check this key before processing and return the previous response if the key already exists.
4.  **Data Types:** All currency values must use `DECIMAL(19,4)` in DB and `BigDecimal` in Java. `Double` or `Float` are strictly prohibited.
5.  **Security:** Passwords and PIN codes must be hashed using BCrypt. Tokens must be JWT with short expiration times.

## 4. DATABASE SCHEMA DESIGN (PostgreSQL 3NF)
-- PostgreSQL 13+ (gen_random_uuid() is built in)
BEGIN;

-- =========================================================
-- Shared trigger function: updated_at
-- =========================================================
CREATE OR REPLACE FUNCTION fn_set_updated_at()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END $$;

-- =========================================================
-- 1. users
-- =========================================================
CREATE TABLE users (
    id            UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    phone         VARCHAR(20)  NOT NULL,
    email         VARCHAR(255),
    full_name     VARCHAR(150) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    pin_hash      VARCHAR(100),
    role          VARCHAR(20)  NOT NULL DEFAULT 'USER',
    status        VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_users_phone  UNIQUE (phone),
    CONSTRAINT uq_users_email  UNIQUE (email),
    CONSTRAINT ck_users_role   CHECK (role   IN ('USER', 'MERCHANT', 'ADMIN')),
    CONSTRAINT ck_users_status CHECK (status IN ('ACTIVE', 'LOCKED', 'CLOSED'))
);

-- =========================================================
-- 2. wallets
-- SYSTEM wallets (SYSTEM_CASH, SYSTEM_FEE) are the counter-parties of
-- the double-entry ledger. SYSTEM_CASH is debit-normal, so its balance may
-- go negative. USER wallets are strictly balance >= 0.
-- Convention: balance = SUM(CREDIT) - SUM(DEBIT).
-- =========================================================
CREATE TABLE wallets (
    id          UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID,
    wallet_type VARCHAR(10)   NOT NULL DEFAULT 'USER',
    system_code VARCHAR(30),
    currency    CHAR(3)       NOT NULL DEFAULT 'VND',
    balance     NUMERIC(19,4) NOT NULL DEFAULT 0,
    status      VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_wallets_user        FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uq_wallets_user_ccy    UNIQUE (user_id, currency),
    CONSTRAINT uq_wallets_system_code UNIQUE (system_code),
    CONSTRAINT uq_wallets_id_ccy      UNIQUE (id, currency),
    CONSTRAINT ck_wallets_type        CHECK (wallet_type IN ('USER', 'SYSTEM')),
    CONSTRAINT ck_wallets_status      CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    CONSTRAINT ck_wallets_balance     CHECK (balance >= 0 OR wallet_type = 'SYSTEM'),
    CONSTRAINT ck_wallets_owner       CHECK (
        (wallet_type = 'USER'   AND user_id IS NOT NULL AND system_code IS NULL) OR
        (wallet_type = 'SYSTEM' AND user_id IS NULL     AND system_code IS NOT NULL)
    )
);
CREATE INDEX idx_wallets_user_id ON wallets (user_id);

-- =========================================================
-- 3. scheduled_transfers
-- =========================================================
CREATE TABLE scheduled_transfers (
    id                    UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id               UUID          NOT NULL,
    source_wallet_id      UUID          NOT NULL,
    destination_wallet_id UUID          NOT NULL,
    amount                NUMERIC(19,4) NOT NULL,
    currency              CHAR(3)       NOT NULL DEFAULT 'VND',
    schedule_type         VARCHAR(10)   NOT NULL,
    cron_expression       VARCHAR(100),
    next_run_at           TIMESTAMPTZ   NOT NULL,
    last_run_at           TIMESTAMPTZ,
    end_at                TIMESTAMPTZ,
    run_count             INT           NOT NULL DEFAULT 0,
    max_runs              INT,
    status                VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    last_error            VARCHAR(500),
    description           VARCHAR(255),
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_sched_user   FOREIGN KEY (user_id)               REFERENCES users (id),
    CONSTRAINT fk_sched_src    FOREIGN KEY (source_wallet_id)      REFERENCES wallets (id),
    CONSTRAINT fk_sched_dst    FOREIGN KEY (destination_wallet_id) REFERENCES wallets (id),
    CONSTRAINT ck_sched_amount CHECK (amount > 0),
    CONSTRAINT ck_sched_wallets_differ CHECK (source_wallet_id <> destination_wallet_id),
    CONSTRAINT ck_sched_type   CHECK (schedule_type IN ('ONCE', 'RECURRING')),
    CONSTRAINT ck_sched_cron   CHECK (
        (schedule_type = 'ONCE'      AND cron_expression IS NULL) OR
        (schedule_type = 'RECURRING' AND cron_expression IS NOT NULL)
    ),
    CONSTRAINT ck_sched_run_count CHECK (run_count >= 0),
    CONSTRAINT ck_sched_max_runs  CHECK (max_runs IS NULL OR max_runs > 0),
    CONSTRAINT ck_sched_status    CHECK (status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED', 'FAILED'))
);
CREATE INDEX idx_sched_user_id ON scheduled_transfers (user_id);
CREATE INDEX idx_sched_src     ON scheduled_transfers (source_wallet_id);
CREATE INDEX idx_sched_dst     ON scheduled_transfers (destination_wallet_id);
CREATE INDEX idx_sched_due     ON scheduled_transfers (next_run_at) WHERE status = 'ACTIVE';

-- =========================================================
-- 4. transactions
-- =========================================================
CREATE TABLE transactions (
    id                    UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    type                  VARCHAR(20)   NOT NULL,
    status                VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    amount                NUMERIC(19,4) NOT NULL,
    fee_amount            NUMERIC(19,4) NOT NULL DEFAULT 0,
    currency              CHAR(3)       NOT NULL DEFAULT 'VND',
    source_wallet_id      UUID,
    destination_wallet_id UUID,
    initiated_by          UUID          NOT NULL,
    scheduled_transfer_id UUID,
    scheduled_run_at      TIMESTAMPTZ,
    reversal_of_id        UUID,
    description           VARCHAR(255),
    failure_reason        VARCHAR(255),
    completed_at          TIMESTAMPTZ,
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_tx_src       FOREIGN KEY (source_wallet_id)      REFERENCES wallets (id),
    CONSTRAINT fk_tx_dst       FOREIGN KEY (destination_wallet_id) REFERENCES wallets (id),
    CONSTRAINT fk_tx_user      FOREIGN KEY (initiated_by)          REFERENCES users (id),
    CONSTRAINT fk_tx_sched     FOREIGN KEY (scheduled_transfer_id) REFERENCES scheduled_transfers (id),
    CONSTRAINT fk_tx_reversal  FOREIGN KEY (reversal_of_id)        REFERENCES transactions (id),
    CONSTRAINT ck_tx_type      CHECK (type   IN ('CASH_IN', 'CASH_OUT', 'TRANSFER', 'REVERSAL')),
    CONSTRAINT ck_tx_status    CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'REVERSED')),
    CONSTRAINT ck_tx_amount    CHECK (amount > 0),
    CONSTRAINT ck_tx_fee       CHECK (fee_amount >= 0),
    CONSTRAINT ck_tx_wallets   CHECK (
        (type = 'CASH_IN'  AND destination_wallet_id IS NOT NULL) OR
        (type = 'CASH_OUT' AND source_wallet_id      IS NOT NULL) OR
        (type = 'TRANSFER' AND source_wallet_id IS NOT NULL
                           AND destination_wallet_id IS NOT NULL
                           AND source_wallet_id <> destination_wallet_id) OR
        (type = 'REVERSAL')
    ),
    CONSTRAINT ck_tx_sched_pair CHECK ((scheduled_transfer_id IS NULL) = (scheduled_run_at IS NULL)),
    CONSTRAINT ck_tx_reversal   CHECK ((type = 'REVERSAL') = (reversal_of_id IS NOT NULL))
);
CREATE INDEX idx_tx_src          ON transactions (source_wallet_id);
CREATE INDEX idx_tx_dst          ON transactions (destination_wallet_id);
CREATE INDEX idx_tx_initiated_by ON transactions (initiated_by, created_at DESC);
CREATE INDEX idx_tx_created_at   ON transactions (created_at);
CREATE INDEX idx_tx_status_time  ON transactions (status, created_at);
CREATE INDEX idx_tx_type_time    ON transactions (type, created_at);
CREATE INDEX idx_tx_reversal_of  ON transactions (reversal_of_id) WHERE reversal_of_id IS NOT NULL;
-- Prevents the scheduler from executing the same scheduled run twice
CREATE UNIQUE INDEX uq_tx_sched_run
    ON transactions (scheduled_transfer_id, scheduled_run_at)
    WHERE scheduled_transfer_id IS NOT NULL;

-- =========================================================
-- 5. idempotency_keys
-- =========================================================
CREATE TABLE idempotency_keys (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID         NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash    CHAR(64)     NOT NULL,
    status          VARCHAR(20)  NOT NULL DEFAULT 'IN_PROGRESS',
    transaction_id  UUID,
    response_status SMALLINT,
    response_body   JSONB,
    expires_at      TIMESTAMPTZ  NOT NULL DEFAULT (now() + INTERVAL '24 hours'),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_idem_user   FOREIGN KEY (user_id)        REFERENCES users (id),
    CONSTRAINT fk_idem_tx     FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT uq_idem_user_key UNIQUE (user_id, idempotency_key),
    CONSTRAINT ck_idem_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED'))
);
CREATE INDEX idx_idem_tx      ON idempotency_keys (transaction_id) WHERE transaction_id IS NOT NULL;
CREATE INDEX idx_idem_expires ON idempotency_keys (expires_at);

-- =========================================================
-- 6. ledger_entries (append-only double-entry)
-- =========================================================
CREATE TABLE ledger_entries (
    id             UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id UUID          NOT NULL,
    wallet_id      UUID          NOT NULL,
    currency       CHAR(3)       NOT NULL,
    direction      VARCHAR(6)    NOT NULL,
    amount         NUMERIC(19,4) NOT NULL,
    balance_after  NUMERIC(19,4) NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_ledger_tx     FOREIGN KEY (transaction_id)      REFERENCES transactions (id),
    CONSTRAINT fk_ledger_wallet FOREIGN KEY (wallet_id, currency) REFERENCES wallets (id, currency),
    CONSTRAINT ck_ledger_dir    CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_ledger_amount CHECK (amount > 0)
);
CREATE INDEX idx_ledger_tx            ON ledger_entries (transaction_id);
CREATE INDEX idx_ledger_wallet_time   ON ledger_entries (wallet_id, created_at DESC);
CREATE INDEX idx_ledger_created_at    ON ledger_entries (created_at);
CREATE INDEX idx_ledger_wallet_dir    ON ledger_entries (wallet_id, direction);

-- Append-only: block UPDATE / DELETE / TRUNCATE
CREATE OR REPLACE FUNCTION fn_ledger_immutable()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'integrity_constraint_violation';
END $$;

CREATE TRIGGER trg_ledger_no_update_delete
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION fn_ledger_immutable();

CREATE TRIGGER trg_ledger_no_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION fn_ledger_immutable();

-- Double-entry invariant, checked at COMMIT: SUM(DEBIT) = SUM(CREDIT) per transaction
CREATE OR REPLACE FUNCTION fn_ledger_assert_balanced()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_debit  NUMERIC(19,4);
    v_credit NUMERIC(19,4);
BEGIN
    SELECT COALESCE(SUM(amount) FILTER (WHERE direction = 'DEBIT'),  0),
           COALESCE(SUM(amount) FILTER (WHERE direction = 'CREDIT'), 0)
      INTO v_debit, v_credit
      FROM ledger_entries
     WHERE transaction_id = NEW.transaction_id;

    IF v_debit <> v_credit THEN
        RAISE EXCEPTION 'Unbalanced ledger for transaction %: debit=% credit=%',
            NEW.transaction_id, v_debit, v_credit
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER trg_ledger_balanced
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION fn_ledger_assert_balanced();

-- =========================================================
-- 7. fee_rules
-- =========================================================
CREATE TABLE fee_rules (
    id               UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_type VARCHAR(20)   NOT NULL,
    currency         CHAR(3)       NOT NULL DEFAULT 'VND',
    fee_type         VARCHAR(20)   NOT NULL,
    flat_amount      NUMERIC(19,4) NOT NULL DEFAULT 0,
    percent_rate     NUMERIC(7,6)  NOT NULL DEFAULT 0,
    min_amount       NUMERIC(19,4) NOT NULL DEFAULT 0,
    max_amount       NUMERIC(19,4),
    min_fee          NUMERIC(19,4) NOT NULL DEFAULT 0,
    max_fee          NUMERIC(19,4),
    is_active        BOOLEAN       NOT NULL DEFAULT TRUE,
    effective_from   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    effective_to     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT ck_fee_tx_type  CHECK (transaction_type IN ('CASH_IN', 'CASH_OUT', 'TRANSFER')),
    CONSTRAINT ck_fee_type     CHECK (fee_type IN ('FLAT', 'PERCENT', 'FLAT_PLUS_PERCENT')),
    CONSTRAINT ck_fee_flat     CHECK (flat_amount >= 0),
    CONSTRAINT ck_fee_rate     CHECK (percent_rate >= 0 AND percent_rate <= 1),
    CONSTRAINT ck_fee_min_amt  CHECK (min_amount >= 0),
    CONSTRAINT ck_fee_max_amt  CHECK (max_amount IS NULL OR max_amount > min_amount),
    CONSTRAINT ck_fee_min_fee  CHECK (min_fee >= 0),
    CONSTRAINT ck_fee_max_fee  CHECK (max_fee IS NULL OR max_fee >= min_fee),
    CONSTRAINT ck_fee_effective CHECK (effective_to IS NULL OR effective_to > effective_from)
);
CREATE INDEX idx_fee_lookup ON fee_rules (transaction_type, currency, effective_from) WHERE is_active;

-- =========================================================
-- 8. limit_rules (user_id NULL = default rule; set = per-user override)
-- =========================================================
CREATE TABLE limit_rules (
    id               UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id          UUID,
    transaction_type VARCHAR(20)   NOT NULL,
    limit_type       VARCHAR(20)   NOT NULL,
    currency         CHAR(3)       NOT NULL DEFAULT 'VND',
    max_amount       NUMERIC(19,4) NOT NULL,
    max_count        INT,
    is_active        BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_limit_user   FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_limit_tx     CHECK (transaction_type IN ('CASH_IN', 'CASH_OUT', 'TRANSFER', 'ALL')),
    CONSTRAINT ck_limit_type   CHECK (limit_type IN ('PER_TRANSACTION', 'DAILY', 'MONTHLY')),
    CONSTRAINT ck_limit_amount CHECK (max_amount > 0),
    CONSTRAINT ck_limit_count  CHECK (max_count IS NULL OR max_count > 0)
);
CREATE INDEX idx_limit_user ON limit_rules (user_id) WHERE user_id IS NOT NULL;
CREATE UNIQUE INDEX uq_limit_default
    ON limit_rules (transaction_type, limit_type, currency)
    WHERE user_id IS NULL AND is_active;
CREATE UNIQUE INDEX uq_limit_user
    ON limit_rules (user_id, transaction_type, limit_type, currency)
    WHERE user_id IS NOT NULL AND is_active;

-- =========================================================
-- 9. webhook_endpoints
-- =========================================================
CREATE TABLE webhook_endpoints (
    id                   UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id              UUID          NOT NULL,
    url                  VARCHAR(2048) NOT NULL,
    secret_encrypted     TEXT          NOT NULL,
    is_active            BOOLEAN       NOT NULL DEFAULT TRUE,
    consecutive_failures INT           NOT NULL DEFAULT 0,
    last_success_at      TIMESTAMPTZ,
    last_failure_at      TIMESTAMPTZ,
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT fk_webhook_user     FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_webhook_url      CHECK (url ~* '^https?://'),
    CONSTRAINT ck_webhook_failures CHECK (consecutive_failures >= 0)
);
CREATE INDEX idx_webhook_user ON webhook_endpoints (user_id) WHERE is_active;

-- =========================================================
-- 10. outbox_events (RabbitMQ + webhook delivery)
-- =========================================================
CREATE TABLE outbox_events (
    id                  UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    destination         VARCHAR(10)  NOT NULL DEFAULT 'RABBITMQ',
    webhook_endpoint_id UUID,
    aggregate_type      VARCHAR(50)  NOT NULL,
    aggregate_id        UUID         NOT NULL,
    event_type          VARCHAR(100) NOT NULL,
    routing_key         VARCHAR(150) NOT NULL,
    payload             JSONB        NOT NULL,
    status              VARCHAR(12)  NOT NULL DEFAULT 'PENDING',
    attempts            INT          NOT NULL DEFAULT 0,
    next_attempt_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at        TIMESTAMPTZ,
    last_error          TEXT,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT fk_outbox_webhook  FOREIGN KEY (webhook_endpoint_id) REFERENCES webhook_endpoints (id),
    CONSTRAINT ck_outbox_dest     CHECK (destination IN ('RABBITMQ', 'WEBHOOK')),
    CONSTRAINT ck_outbox_status   CHECK (status IN ('PENDING', 'PROCESSING', 'PUBLISHED', 'FAILED')),
    CONSTRAINT ck_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_outbox_webhook  CHECK ((destination = 'WEBHOOK') = (webhook_endpoint_id IS NOT NULL))
);
CREATE INDEX idx_outbox_poll      ON outbox_events (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX idx_outbox_aggregate ON outbox_events (aggregate_type, aggregate_id);
CREATE INDEX idx_outbox_webhook   ON outbox_events (webhook_endpoint_id) WHERE webhook_endpoint_id IS NOT NULL;
CREATE INDEX idx_outbox_created   ON outbox_events (created_at);

-- =========================================================
-- updated_at triggers
-- =========================================================
DO $$
DECLARE
    t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY[
        'users', 'wallets', 'scheduled_transfers', 'transactions',
        'idempotency_keys', 'fee_rules', 'limit_rules',
        'webhook_endpoints', 'outbox_events'
    ]
    LOOP
        EXECUTE format(
            'CREATE TRIGGER trg_%I_updated_at BEFORE UPDATE ON %I
             FOR EACH ROW EXECUTE FUNCTION fn_set_updated_at()', t, t);
    END LOOP;
END $$;

-- =========================================================
-- Seed: system wallets (double-entry counter-parties)
-- =========================================================
INSERT INTO wallets (wallet_type, system_code, currency, balance)
VALUES ('SYSTEM', 'SYSTEM_CASH', 'VND', 0),
       ('SYSTEM', 'SYSTEM_FEE',  'VND', 0)
ON CONFLICT DO NOTHING;

COMMIT;


## 5. PROJECT ROADMAP (45 DAYS)
*   **Phase 1 (Days 1-6): DB Design & Core Setup.** Flyway migrations, JPA Entities, Auth foundation (Register/Login).
*   **Phase 2 (Days 7-18): Core MVP & Locking.** JWT Filters, Cash-in/out, P2P Transfer API. Implementation of Pessimistic Locking and Idempotency. JMeter concurrency testing.
*   **Phase 3 (Days 19-28): Mobile & Web Integration.** Flutter UI (QR, OTP), React Admin Dashboard. Connecting to real APIs.
*   **Phase 4 (Days 29-35): The 4 Extensions.** 
    1. Merchant Webhooks (HMAC signatures).
    2. Async Notifications (RabbitMQ + Outbox pattern).
    3. Fee & Limit Engine.
    4. Scheduled Transfers (@Scheduled/ShedLock).
*   **Buffer (Days 36-40):** Integration bug fixing. No new features.
*   **Phase 5 (Days 41-45): Testing & Deployment.** E2E testing, Dockerfile, `docker-compose.yml`, JMeter reporting.

## 6. RULES OF ENGAGEMENT FOR AI ASSISTANT
When generating code, providing advice, or reviewing the user's work, you MUST follow these rules:
1.  **Explain Before Coding:** Always briefly explain the architectural decision or pattern before dumping code.
2.  **Step-by-Step:** Do not generate the entire project at once. Wait for the user to specify which Phase or Module they are working on.
3.  **Security First:** Never hardcode credentials. Always use environment variables (`application.yml` via `${ENV_VAR}`).
4.  **Transaction Boundaries:** When reviewing service methods, rigorously check the `@Transactional` boundaries, isolation levels, and locking mechanisms. Warn the user if they are doing API calls (like sending emails) inside a database transaction block.
5.  **No Hallucinations:** Only use stable, official libraries for Spring Boot 3.x and Java 17.
-- Task 18: default fee and limit rules. These are business DATA (an ADMIN changes them through
-- /api/v1/admin/fee-rules and /api/v1/admin/limit-rules), seeded here so every environment starts
-- with the same sensible defaults. Amount bands are [min_amount, max_amount): inclusive lower bound.

-- Fees: the debited side pays ON TOP of the amount; the fee is credited to SYSTEM_FEE.
INSERT INTO fee_rules (transaction_type, currency, fee_type, flat_amount, percent_rate,
                       min_amount, max_amount, min_fee, max_fee)
VALUES
    -- P2P transfers: free below 10,000,000 VND. From 10M: 0.1%, at least 10,000 (= 0.1% of 10M,
    -- so no jump at the band edge) and at most 30,000 (reached at 30M; big transfers stay cheap).
    ('TRANSFER', 'VND', 'PERCENT',            0,    0.001000, 10000000, NULL, 10000, 30000),
    -- Withdrawals to the linked bank: free below 1,000,000. From 1M: 1,000 fixed (bank transfer
    -- cost) + 0.05%, at least 2,000, at most 15,000.
    ('CASH_OUT', 'VND', 'FLAT_PLUS_PERCENT', 1000, 0.000500,  1000000, NULL,  2000, 15000);
-- Top-ups (CASH_IN) are free: no rule means no fee.

-- Default limits (user_id NULL); a per-user row with the same (type, limit, currency) overrides one.
INSERT INTO limit_rules (user_id, transaction_type, limit_type, currency, max_amount, max_count)
VALUES
    (NULL, 'TRANSFER', 'PER_TRANSACTION', 'VND',   50000000, NULL),  -- one transfer <= 50M
    (NULL, 'TRANSFER', 'DAILY',           'VND',  200000000,  300),  -- per Asia/Ho_Chi_Minh day
    (NULL, 'CASH_IN',  'DAILY',           'VND',  200000000, NULL),
    (NULL, 'CASH_OUT', 'DAILY',           'VND',  100000000, NULL),
    (NULL, 'ALL',      'MONTHLY',         'VND', 2000000000, 3000)   -- every type together, per calendar month
ON CONFLICT (transaction_type, limit_type, currency) WHERE user_id IS NULL AND is_active DO NOTHING;

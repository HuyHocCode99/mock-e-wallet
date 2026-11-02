-- Expected values are in the comments. Run after each scenario (verify.sh does it).
\pset footer off
\echo '== Global invariants (all scenarios) =='
SELECT (SELECT count(*) FROM wallets WHERE wallet_type = 'USER' AND balance < 0)         AS negative_user_wallets,   -- expect 0
       (SELECT count(*) FROM wallets w
          LEFT JOIN (SELECT wallet_id, SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END) s
                       FROM ledger_entries GROUP BY wallet_id) l ON l.wallet_id = w.id
         WHERE w.balance <> COALESCE(l.s, 0))                                               AS wallets_not_matching_ledger, -- expect 0
       (SELECT SUM(balance) FROM wallets)                                                    AS sum_of_all_wallets,      -- expect 0
       (SELECT count(*) FROM transactions WHERE status = 'PENDING')                          AS pending_transactions;    -- expect 0

\echo '== Scenario B: hot receiver =='
SELECT w.balance AS hot_balance,
       (SELECT count(*) FROM transactions t WHERE t.destination_wallet_id = w.id AND t.type = 'TRANSFER') AS transfers_received
  FROM wallets w WHERE w.user_id = :'hot';                       -- hot_balance = transfers_received x 1

\echo '== Scenario C: drain source (seeded with 100 x 10) =='
SELECT w.balance AS drain_balance,                               -- expect 0.0000
       (SELECT count(*) FROM transactions t WHERE t.source_wallet_id = w.id AND t.type = 'TRANSFER') AS successful_transfers -- expect 100
  FROM wallets w WHERE w.user_id = :'drain';

\echo '== Scenario D: duplicate idempotency key =='
SELECT count(*) AS transfers_from_dup_sender                     -- expect +1 per D run
  FROM transactions t JOIN wallets w ON w.id = t.source_wallet_id
 WHERE w.user_id = :'dup' AND t.type = 'TRANSFER';

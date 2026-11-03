-- Task 19: consecutive failed runs of a scheduled transfer. Cannot be derived from existing data:
-- a failed run rolls back (no transactions row) and last_error keeps only the latest error.
-- Reset to 0 on success; at app.schedule.pause-after-failures the schedule is PAUSED.
ALTER TABLE scheduled_transfers
    ADD COLUMN consecutive_failures INT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_sched_failures CHECK (consecutive_failures >= 0);

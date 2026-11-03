package com.mockwallet.transaction.entity;

public enum ScheduleType {
    /** One run at next_run_at. */
    ONCE,
    /** Runs on cron_expression until cancelled, max_runs or end_at. */
    RECURRING
}

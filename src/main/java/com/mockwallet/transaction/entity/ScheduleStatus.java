package com.mockwallet.transaction.entity;

/** ACTIVE (due runs execute) -> PAUSED/ACTIVE (user, or too many failures) -> COMPLETED | CANCELLED | FAILED (ONCE). */
public enum ScheduleStatus {
    ACTIVE, PAUSED, COMPLETED, CANCELLED, FAILED
}

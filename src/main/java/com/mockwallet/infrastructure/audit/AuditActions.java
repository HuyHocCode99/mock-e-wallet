package com.mockwallet.infrastructure.audit;

/** Values of admin_audit_log.action / target_type. Strings, so modules do not share an enum. */
public final class AuditActions {

    public static final String USER_LOCK = "USER_LOCK";
    public static final String USER_UNLOCK = "USER_UNLOCK";
    public static final String USER_ROLE_CHANGE = "USER_ROLE_CHANGE";
    public static final String WALLET_FREEZE = "WALLET_FREEZE";
    public static final String WALLET_UNFREEZE = "WALLET_UNFREEZE";
    public static final String TRANSACTION_REVERSE = "TRANSACTION_REVERSE";
    public static final String FEE_RULE_CREATE = "FEE_RULE_CREATE";
    public static final String FEE_RULE_UPDATE = "FEE_RULE_UPDATE";
    public static final String LIMIT_RULE_CREATE = "LIMIT_RULE_CREATE";
    public static final String LIMIT_RULE_UPDATE = "LIMIT_RULE_UPDATE";
    public static final String OUTBOX_REQUEUE = "OUTBOX_REQUEUE";
    public static final String OUTBOX_REQUEUE_ALL = "OUTBOX_REQUEUE_ALL";
    public static final String SCHEDULE_CANCEL = "SCHEDULE_CANCEL";

    public static final String TARGET_USER = "USER";
    public static final String TARGET_WALLET = "WALLET";
    public static final String TARGET_TRANSACTION = "TRANSACTION";
    public static final String TARGET_FEE_RULE = "FEE_RULE";
    public static final String TARGET_LIMIT_RULE = "LIMIT_RULE";
    public static final String TARGET_OUTBOX_EVENT = "OUTBOX_EVENT";
    public static final String TARGET_SCHEDULE = "SCHEDULED_TRANSFER";

    private AuditActions() {
    }
}

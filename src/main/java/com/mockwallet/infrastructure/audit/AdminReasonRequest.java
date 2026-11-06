package com.mockwallet.infrastructure.audit;

import jakarta.validation.constraints.Size;

/** Optional body of admin actions (lock, freeze...): why it was done, kept in admin_audit_log. */
public record AdminReasonRequest(@Size(max = 255) String reason) {

    /** Null body or blank reason means "no reason given". */
    public static String reasonOf(AdminReasonRequest body) {
        return body == null ? null : AdminAuditService.normalizeReason(body.reason());
    }
}

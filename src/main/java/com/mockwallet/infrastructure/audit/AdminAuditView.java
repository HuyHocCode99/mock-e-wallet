package com.mockwallet.infrastructure.audit;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record AdminAuditView(UUID id, UUID adminId, String action, String targetType, UUID targetId,
                             String reason, JsonNode details, Instant createdAt) {

    static AdminAuditView of(AdminAuditEntry e) {
        return new AdminAuditView(e.getId(), e.getAdminId(), e.getAction(), e.getTargetType(), e.getTargetId(),
                e.getReason(), e.getDetails(), e.getCreatedAt());
    }
}

package com.mockwallet.infrastructure.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface AdminAuditRepository extends JpaRepository<AdminAuditEntry, UUID>, JpaSpecificationExecutor<AdminAuditEntry> {
}

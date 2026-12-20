package com.privacyshield.repository;

import com.privacyshield.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AuditRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findByScanIdOrderByTimestampDesc(Long scanId);
    List<AuditLog> findAllByOrderByTimestampDesc();
}
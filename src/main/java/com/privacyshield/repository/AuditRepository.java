package com.privacyshield.repository;

import com.privacyshield.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Repository
public interface AuditRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findByScanIdOrderByTimestampDesc(Long scanId);
    List<AuditLog> findAllByOrderByTimestampDesc();

    List<AuditLog> findByScanSessionIdOrderByTimestampDesc(String sessionId);

    @Transactional
    void deleteByScanSessionId(String sessionId);

    @Transactional
    void deleteByScanScannedAtBefore(Instant cutoff);
}
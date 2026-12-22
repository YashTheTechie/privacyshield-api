package com.privacyshield.repository;

import com.privacyshield.entity.Scan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Repository
public interface ScanRepository extends JpaRepository<Scan, Long> {
    List<Scan> findByUserIdOrderByScannedAtDesc(Long userId);
    List<Scan> findAllByOrderByScannedAtDesc();

    List<Scan> findBySessionIdOrderByScannedAtDesc(String sessionId);

    @Transactional
    void deleteBySessionId(String sessionId);

    @Transactional
    void deleteByScannedAtBefore(Instant cutoff);
}
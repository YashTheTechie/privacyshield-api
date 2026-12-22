package com.privacyshield.service;

import com.privacyshield.entity.AuditLog;
import com.privacyshield.entity.Scan;
import com.privacyshield.repository.AuditRepository;
import com.privacyshield.repository.ScanRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@Service
public class ReportService {

    private final ScanRepository scanRepository;
    private final AuditRepository auditRepository;

    public ReportService(ScanRepository scanRepository, AuditRepository auditRepository) {
        this.scanRepository = scanRepository;
        this.auditRepository = auditRepository;
    }

    public List<Scan> getAllScans() {
        return scanRepository.findAllByOrderByScannedAtDesc();
    }

    public List<AuditLog> getAllAuditLogs() {
        return auditRepository.findAllByOrderByTimestampDesc();
    }

    public Map<String, Object> getSummary() {
        List<Scan> scans = scanRepository.findAll();
        return buildSummary(scans, auditRepository.count());
    }

    public List<Scan> getScansBySession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Collections.emptyList();
        }
        return scanRepository.findBySessionIdOrderByScannedAtDesc(sessionId.trim());
    }

    public List<AuditLog> getAuditLogsBySession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Collections.emptyList();
        }
        return auditRepository.findByScanSessionIdOrderByTimestampDesc(sessionId.trim());
    }

    public Map<String, Object> getSummary(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Map.of(
                    "totalScans", 0,
                    "highRiskScans", 0L,
                    "totalFindings", 0,
                    "totalAuditLogs", 0L
            );
        }
        String sid = sessionId.trim();
        List<Scan> scans = scanRepository.findBySessionIdOrderByScannedAtDesc(sid);
        long auditCount = auditRepository.findByScanSessionIdOrderByTimestampDesc(sid).size();
        return buildSummary(scans, auditCount);
    }

    @Transactional
    public void clearSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        String sid = sessionId.trim();
        auditRepository.deleteByScanSessionId(sid);
        scanRepository.deleteBySessionId(sid);
    }

    private Map<String, Object> buildSummary(List<Scan> scans, long auditCount) {
        long highRiskCount = scans.stream()
                .filter(s -> "HIGH".equalsIgnoreCase(s.getRiskLevel()) || "CRITICAL".equalsIgnoreCase(s.getRiskLevel()))
                .count();
        int totalFindings = scans.stream().mapToInt(Scan::getFindingsCount).sum();

        return Map.of(
                "totalScans", scans.size(),
                "highRiskScans", highRiskCount,
                "totalFindings", totalFindings,
                "totalAuditLogs", auditCount
        );
    }
}
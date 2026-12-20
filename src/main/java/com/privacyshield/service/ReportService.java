package com.privacyshield.service;

import com.privacyshield.entity.AuditLog;
import com.privacyshield.entity.Scan;
import com.privacyshield.repository.AuditRepository;
import com.privacyshield.repository.ScanRepository;
import org.springframework.stereotype.Service;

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
        long highRiskCount = scans.stream()
                .filter(s -> "HIGH".equalsIgnoreCase(s.getRiskLevel()) || "CRITICAL".equalsIgnoreCase(s.getRiskLevel()))
                .count();
        int totalFindings = scans.stream().mapToInt(Scan::getFindingsCount).sum();

        return Map.of(
                "totalScans", scans.size(),
                "highRiskScans", highRiskCount,
                "totalFindings", totalFindings,
                "totalAuditLogs", auditRepository.count()
        );
    }
}
package com.privacyshield.controller;

import com.privacyshield.entity.AuditLog;
import com.privacyshield.entity.Scan;
import com.privacyshield.service.ReportService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final ReportService reportService;

    public ReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> getSummary(
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId) {
        return ResponseEntity.ok(reportService.getSummary(sessionId));
    }

    @GetMapping("/scans")
    public ResponseEntity<List<Scan>> getScans(
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId) {
        return ResponseEntity.ok(reportService.getScansBySession(sessionId));
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<List<AuditLog>> getAuditLogs(
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId) {
        return ResponseEntity.ok(reportService.getAuditLogsBySession(sessionId));
    }

    @PostMapping("/session/clear")
    public ResponseEntity<Void> clearSession(
            @RequestParam(value = "sessionId", required = false) String sessionIdParam,
            @RequestHeader(value = "X-Session-Id", required = false) String sessionIdHeader) {
        String sid = (sessionIdParam != null && !sessionIdParam.isBlank()) ? sessionIdParam : sessionIdHeader;
        if (sid != null && !sid.isBlank()) {
            reportService.clearSession(sid.trim());
        }
        return ResponseEntity.noContent().build();
    }
}

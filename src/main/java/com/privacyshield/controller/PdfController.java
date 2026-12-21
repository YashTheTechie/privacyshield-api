package com.privacyshield.controller;

import com.privacyshield.entity.AuditLog;
import com.privacyshield.entity.Scan;
import com.privacyshield.repository.AuditRepository;
import com.privacyshield.repository.ScanRepository;
import com.privacyshield.service.PdfRedactionService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/pdf")
public class PdfController {

    private static final Map<String, Pattern> PATTERNS = Map.of(
            "EMAIL", Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"),
            "PHONE", Pattern.compile("(\\+91[-\\s]?)?[6-9]\\d{9}\\b"),
            "AADHAAR", Pattern.compile("\\b\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}\\b"),
            "PAN", Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b")
    );

    private final PdfRedactionService pdfRedactionService;
    private final ScanRepository scanRepository;
    private final AuditRepository auditRepository;

    public PdfController(PdfRedactionService pdfRedactionService,
                         ScanRepository scanRepository,
                         AuditRepository auditRepository) {
        this.pdfRedactionService = pdfRedactionService;
        this.scanRepository = scanRepository;
        this.auditRepository = auditRepository;
    }

    @PostMapping(value = "/redact-export", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> redactAndExportPdf(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "format", defaultValue = "REDACTED") String format,
            @RequestParam(value = "customKeywords", required = false) List<String> customKeywords
    ) throws IOException {

        String originalText = extractAnyText(file);
        Map<String, Integer> counts = new LinkedHashMap<>();
        String redactedText = originalText;

        int totalFindings = 0;
        for (Map.Entry<String, Pattern> entry : PATTERNS.entrySet()) {
            String category = entry.getKey();
            Matcher matcher = entry.getValue().matcher(redactedText);
            String replacement = "CATEGORY".equalsIgnoreCase(format) ? "[" + category + "]" : "[REDACTED]";

            int count = 0;
            StringBuffer sb = new StringBuffer();
            while (matcher.find()) {
                count++;
                matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(sb);
            redactedText = sb.toString();
            counts.put(category, count);
            totalFindings += count;
        }

        if (customKeywords != null) {
            int kwCount = 0;
            for (String kw : customKeywords) {
                if (kw != null && !kw.isBlank()) {
                    String replacement = "CATEGORY".equalsIgnoreCase(format) ? "[KEYWORD]" : "[REDACTED]";
                    Pattern kwPattern = Pattern.compile(Pattern.quote(kw.trim()), Pattern.CASE_INSENSITIVE);
                    Matcher matcher = kwPattern.matcher(redactedText);
                    StringBuffer sb = new StringBuffer();
                    while (matcher.find()) {
                        kwCount++;
                        matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
                    }
                    matcher.appendTail(sb);
                    redactedText = sb.toString();
                }
            }
            counts.put("CUSTOM_KEYWORD", kwCount);
            totalFindings += kwCount;
        }

        String originalFileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document.pdf";
        byte[] cleanPdf = originalFileName.toLowerCase().endsWith(".pdf")
                ? pdfRedactionService.redactPdfPreservingLayout(file.getBytes(), customKeywords)
                : pdfRedactionService.createCleanRedactedPdf(redactedText);

        Scan scan = new Scan();
        scan.setFileName(originalFileName);
        scan.setFindingsCount(totalFindings);
        scan.setRiskScore(Math.min(100, totalFindings * 15));
        scan.setRiskLevel(totalFindings >= 5 ? "HIGH" : totalFindings >= 2 ? "MEDIUM" : "LOW");
        Scan saved = scanRepository.save(scan);

        auditRepository.save(new AuditLog(
                saved,
                "PDF_REDACTED_EXPORT",
                "Format: " + format + ", Findings: " + counts
        ));

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=redacted_" + scan.getFileName())
                .contentType(MediaType.APPLICATION_PDF)
                .body(cleanPdf);
    }

    @PostMapping(value = "/manual-redact", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> manualRedact(
            @RequestParam("file") MultipartFile file,
            @RequestParam("boxes") String boxesJson
    ) throws IOException {
        String originalFileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document.pdf";
        byte[] cleanPdf = pdfRedactionService.redactManualBoxes(file.getBytes(), originalFileName, boxesJson);

        String baseName = originalFileName.replaceAll("\\.[^.]+$", "");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=redacted_" + baseName + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(cleanPdf);
    }

    @PostMapping(value = "/verify-redaction", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> verifyRedaction(
            @RequestParam("file") MultipartFile redactedPdf,
            @RequestParam("originalValues") List<String> originalValues
    ) throws IOException {
        List<String> leaked = pdfRedactionService.findLeakedValues(redactedPdf.getBytes(), originalValues);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("safe", leaked.isEmpty());
        result.put("leakedCount", leaked.size());
        result.put("leakedValues", leaked);
        return ResponseEntity.ok(result);
    }

    @PostMapping(value = "/batch-scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<List<Map<String, Object>>> batchScan(
            @RequestParam("files") MultipartFile[] files
    ) throws IOException {
        List<Map<String, Object>> reports = new ArrayList<>();
        for (MultipartFile file : files) {
            String text = extractAnyText(file);
            Map<String, Integer> counts = new LinkedHashMap<>();
            int total = 0;
            for (Map.Entry<String, Pattern> entry : PATTERNS.entrySet()) {
                Matcher m = entry.getValue().matcher(text);
                int c = 0;
                while (m.find()) c++;
                counts.put(entry.getKey(), c);
                total += c;
            }
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("fileName", file.getOriginalFilename());
            report.put("totalFindings", total);
            report.put("countsByCategory", counts);
            reports.add(report);
        }
        return ResponseEntity.ok(reports);
    }

    private String extractAnyText(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        if (name.endsWith(".txt")) {
            return new String(file.getBytes(), StandardCharsets.UTF_8);
        }
        return pdfRedactionService.extractText(file.getBytes());
    }
}
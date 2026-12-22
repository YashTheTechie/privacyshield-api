package com.privacyshield.controller;

import com.privacyshield.entity.AuditLog;
import com.privacyshield.entity.Scan;
import com.privacyshield.repository.AuditRepository;
import com.privacyshield.repository.ScanRepository;
import com.privacyshield.service.OcrService;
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

    private static final Map<String, Pattern> PATTERNS = new LinkedHashMap<>();
    static {
        PATTERNS.put("CARD", Pattern.compile("\\b(?:\\d[ -]*?){13,16}\\b"));
        PATTERNS.put("EMAIL", Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"));
        PATTERNS.put("UPI", Pattern.compile("\\b[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}(?!\\.[a-zA-Z])\\b"));
        PATTERNS.put("IFSC", Pattern.compile("\\b[A-Z]{4}0[A-Z0-9]{6}\\b"));
        PATTERNS.put("PHONE", Pattern.compile("(\\+91[-\\s]?)?[6-9]\\d{9}\\b"));
        PATTERNS.put("PAN", Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b"));
        PATTERNS.put("AADHAAR", Pattern.compile("\\b\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}\\b"));
        PATTERNS.put("NAME_HONORIFIC", Pattern.compile("\\b(?:Mr|Mrs|Ms|Miss|Dr|Prof|Shri|Smt)\\.?[ \\t]+([A-Z][a-z]+(?:[ \\t]+[A-Z]\\.?)*(?:[ \\t]+[A-Z][a-z]+){0,2})\\b"));
        PATTERNS.put("NAME_LABELED", Pattern.compile("(?i)\\b(?:full[ \\t]+name|name|patient(?:[ \\t]+name)?|applicant(?:[ \\t]+name)?|employee(?:[ \\t]+name)?|customer(?:[ \\t]+name)?|holder|s/o|d/o|w/o|c/o)[ \\t]*[:\\-][ \\t]*([A-Z][a-zA-Z]+(?:[ \\t]+[A-Z][a-zA-Z.]+){0,2})"));
    }

    private static final Set<String> NAME_STOP_WORDS = Set.of(
            "email", "phone", "mobile", "address", "date", "signature",
            "na", "not", "none", "null", "unknown", "pan", "aadhaar"
    );

    private final PdfRedactionService pdfRedactionService;
    private final OcrService ocrService;
    private final ScanRepository scanRepository;
    private final AuditRepository auditRepository;

    public PdfController(PdfRedactionService pdfRedactionService,
                         OcrService ocrService,
                         ScanRepository scanRepository,
                         AuditRepository auditRepository) {
        this.pdfRedactionService = pdfRedactionService;
        this.ocrService = ocrService;
        this.scanRepository = scanRepository;
        this.auditRepository = auditRepository;
    }

    @PostMapping(value = "/redact-export", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> redactAndExportPdf(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "format", defaultValue = "REDACTED") String format,
            @RequestParam(value = "customKeywords", required = false) List<String> customKeywords,
            @RequestParam(value = "excludedTypes", required = false) List<String> excludedTypes,
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId
    ) throws IOException {

        Set<String> excluded = new HashSet<>();
        if (excludedTypes != null) {
            for (String type : excludedTypes) {
                if (type != null && !type.isBlank()) {
                    excluded.add(type.trim().toUpperCase(Locale.ROOT));
                }
            }
        }

        String originalText = extractAnyText(file);
        Map<String, Integer> counts = new LinkedHashMap<>();
        String redactedText = originalText;

        int totalFindings = 0;
        for (Map.Entry<String, Pattern> entry : PATTERNS.entrySet()) {
            String rawKey = entry.getKey();
            boolean isName = rawKey.startsWith("NAME_");
            String category = isName ? "NAME" : rawKey;

            if (excluded.contains(category)) {
                counts.put(category, counts.getOrDefault(category, 0));
                continue;
            }

            Matcher matcher = entry.getValue().matcher(redactedText);
            int count = 0;
            StringBuffer sb = new StringBuffer();
            while (matcher.find()) {
                String matched = isName ? matcher.group(1) : matcher.group();
                if (isName && NAME_STOP_WORDS.contains(matched.trim().toLowerCase(Locale.ROOT))) {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group()));
                    continue;
                }
                count++;
                String replacement;
                if ("PARTIAL".equalsIgnoreCase(format)) {
                    replacement = maskPartial(category, matched);
                } else if ("CATEGORY".equalsIgnoreCase(format)) {
                    replacement = "[" + category + "]";
                } else {
                    replacement = "[REDACTED]";
                }

                if (isName) {
                    String full = matcher.group();
                    int relStart = matcher.start(1) - matcher.start();
                    int relEnd = matcher.end(1) - matcher.start();
                    String updated = full.substring(0, relStart) + replacement + full.substring(relEnd);
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(updated));
                } else {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
                }
            }
            matcher.appendTail(sb);
            redactedText = sb.toString();
            counts.put(category, counts.getOrDefault(category, 0) + count);
            totalFindings += count;
        }

        if (customKeywords != null && !excluded.contains("KEYWORD")) {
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
        List<String> activeKeywords = excluded.contains("KEYWORD") ? Collections.emptyList() : customKeywords;
        byte[] cleanPdf = originalFileName.toLowerCase().endsWith(".pdf")
                ? pdfRedactionService.redactPdfPreservingLayout(file.getBytes(), activeKeywords, excluded, format)
                : pdfRedactionService.createCleanRedactedPdf(redactedText);

        String sha256 = pdfRedactionService.sha256Hex(cleanPdf);
        String extractedAfter = pdfRedactionService.extractText(cleanPdf);
        int leakedCount = countLeakedPatterns(extractedAfter, excluded);
        boolean verifiedSafe = leakedCount == 0;

        Scan scan = new Scan();
        scan.setSessionId(resolveSessionId(sessionId));
        scan.setFileName(originalFileName);
        scan.setFindingsCount(totalFindings);
        scan.setRiskScore(Math.min(100, totalFindings * 15));
        scan.setRiskLevel(totalFindings >= 5 ? "HIGH" : totalFindings >= 2 ? "MEDIUM" : "LOW");
        Scan saved = scanRepository.save(scan);

        auditRepository.save(new AuditLog(
                saved,
                "PDF_REDACTED_EXPORT",
                "Format: " + format + ", Findings: " + counts + ", Excluded: " + excluded + ", VerifiedSafe: " + verifiedSafe + ", Leaked: " + leakedCount
        ));

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=redacted_" + scan.getFileName())
                .header("Access-Control-Expose-Headers", "X-Output-SHA256, X-Verified-Safe, X-Leaked-Count")
                .header("X-Output-SHA256", sha256)
                .header("X-Verified-Safe", String.valueOf(verifiedSafe))
                .header("X-Leaked-Count", String.valueOf(leakedCount))
                .contentType(MediaType.APPLICATION_PDF)
                .body(cleanPdf);
    }

    @PostMapping(value = "/detect-boxes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<List<Map<String, Object>>> detectBoxes(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "customKeywords", required = false) List<String> customKeywords
    ) throws IOException {
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        byte[] bytes = file.getBytes();

        if (name.endsWith(".pdf")) {
            List<Map<String, Object>> boxes = pdfRedactionService.detectNormalizedBoxes(bytes, customKeywords);
            if (boxes.isEmpty()) {
                boxes = ocrService.detectBoxesInScannedPdf(bytes);
            }
            return ResponseEntity.ok(boxes);
        }
        if (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            return ResponseEntity.ok(ocrService.detectBoxesInImage(bytes));
        }
        return ResponseEntity.ok(Collections.emptyList());
    }

    @PostMapping(value = "/manual-redact", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> manualRedact(
            @RequestParam("file") MultipartFile file,
            @RequestParam("boxes") String boxesJson,
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId
    ) throws IOException {
        String originalFileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document.pdf";
        byte[] cleanPdf = pdfRedactionService.redactManualBoxes(file.getBytes(), originalFileName, boxesJson);
        String sha256 = pdfRedactionService.sha256Hex(cleanPdf);

        String extractedAfter = pdfRedactionService.extractText(cleanPdf);
        int leakedCount = countLeakedPatterns(extractedAfter, Collections.emptySet());
        boolean verifiedSafe = leakedCount == 0 && extractedAfter.trim().isEmpty();

        int boxCount = boxesJson == null ? 0 : Math.max(0, boxesJson.split("\\{").length - 1);
        Scan scan = new Scan();
        scan.setSessionId(resolveSessionId(sessionId));
        scan.setFileName(originalFileName);
        scan.setFindingsCount(boxCount);
        scan.setRiskScore(Math.min(100, boxCount * 15));
        scan.setRiskLevel(boxCount >= 5 ? "HIGH" : boxCount >= 2 ? "MEDIUM" : "LOW");
        Scan saved = scanRepository.save(scan);

        auditRepository.save(new AuditLog(
                saved,
                "MANUAL_REDACTED_EXPORT",
                "Boxes: " + boxCount + ", MetadataStripped: true, VerifiedSafe: " + verifiedSafe + ", SHA256: " + sha256
        ));

        String baseName = originalFileName.replaceAll("\\.[^.]+$", "");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=redacted_" + baseName + ".pdf")
                .header("Access-Control-Expose-Headers", "X-Output-SHA256, X-Boxes-Applied, X-Verified-Safe, X-Leaked-Count")
                .header("X-Output-SHA256", sha256)
                .header("X-Boxes-Applied", String.valueOf(boxCount))
                .header("X-Verified-Safe", String.valueOf(verifiedSafe))
                .header("X-Leaked-Count", String.valueOf(leakedCount))
                .contentType(MediaType.APPLICATION_PDF)
                .body(cleanPdf);
    }

    @PostMapping(value = "/certificate")
    public ResponseEntity<byte[]> downloadCertificate(
            @RequestParam("fileName") String fileName,
            @RequestParam("boxCount") int boxCount,
            @RequestParam("sha256") String sha256
    ) throws IOException {
        byte[] cert = pdfRedactionService.createRedactionCertificatePdf(fileName, boxCount, sha256);
        String baseName = fileName.replaceAll("\\.[^.]+$", "");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=certificate_" + baseName + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(cert);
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
                String category = entry.getKey().startsWith("NAME_") ? "NAME" : entry.getKey();
                Matcher m = entry.getValue().matcher(text);
                int c = 0;
                while (m.find()) c++;
                counts.put(category, counts.getOrDefault(category, 0) + c);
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

    private String resolveSessionId(String sessionId) {
        return (sessionId == null || sessionId.isBlank()) ? "anonymous" : sessionId.trim();
    }

    private String extractAnyText(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        if (name.endsWith(".txt")) {
            return new String(file.getBytes(), StandardCharsets.UTF_8);
        }
        return pdfRedactionService.extractText(file.getBytes());
    }

    private int countLeakedPatterns(String text, Set<String> excluded) {
        if (text == null || text.isBlank()) return 0;
        int leaked = 0;
        for (Map.Entry<String, Pattern> entry : PATTERNS.entrySet()) {
            String category = entry.getKey().startsWith("NAME_") ? "NAME" : entry.getKey();
            if (excluded.contains(category)) continue;
            Matcher m = entry.getValue().matcher(text);
            while (m.find()) leaked++;
        }
        return leaked;
    }

    private String maskPartial(String category, String value) {
        if (value == null || value.isBlank()) return "[REDACTED]";

        if ("EMAIL".equals(category) || "UPI".equals(category)) {
            int at = value.indexOf('@');
            if (at <= 1) return "X***" + (at >= 0 ? value.substring(at) : "");
            return value.charAt(0) + "***" + value.substring(at);
        }

        if ("NAME".equals(category)) {
            String[] parts = value.trim().split("\\s+");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(' ');
                String p = parts[i];
                sb.append(p.length() <= 1 ? p + "*" : p.charAt(0) + "***");
            }
            return sb.toString();
        }

        String digits = value.replaceAll("\\D", "");
        if ("PHONE".equals(category)) {
            return digits.length() < 4 ? "XXXXXX" : "XXXXXX" + digits.substring(digits.length() - 4);
        }
        if ("AADHAAR".equals(category)) {
            return digits.length() < 4 ? "XXXX XXXX XXXX" : "XXXX XXXX " + digits.substring(digits.length() - 4);
        }
        if ("CARD".equals(category)) {
            return digits.length() < 4 ? "XXXX XXXX XXXX XXXX" : "XXXX XXXX XXXX " + digits.substring(digits.length() - 4);
        }
        if ("PAN".equals(category) || "IFSC".equals(category)) {
            return value.length() < 4 ? "XXXXXX****" : "XXXXXX" + value.substring(value.length() - 4);
        }

        return "[REDACTED]";
    }
}

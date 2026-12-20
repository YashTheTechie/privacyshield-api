package com.privacyshield.controller;

import com.privacyshield.dto.DetectionResponse;
import com.privacyshield.service.DetectionService;
import com.privacyshield.service.DocumentService;
import com.privacyshield.service.DocumentService.VerificationResult;
import com.privacyshield.service.RedactionService;
import com.privacyshield.service.RedactionService.RedactionResult;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService documentService;
    private final DetectionService detectionService;
    private final RedactionService redactionService;

    public DocumentController(DocumentService documentService,
                              DetectionService detectionService,
                              RedactionService redactionService) {
        this.documentService = documentService;
        this.detectionService = detectionService;
        this.redactionService = redactionService;
    }

    @PostMapping(value = "/scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DetectionResponse> scanDocument(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "customKeywords", required = false) String customKeywords
    ) throws IOException {
        String text = documentService.extractText(file);
        List<String> keywords = parseCommaSeparated(customKeywords);
        DetectionResponse response = detectionService.detectSensitiveData(text, keywords);
        return ResponseEntity.ok(response);
    }

    @PostMapping(value = "/redact", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> redactDocument(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "valuesToRedact", required = false) String valuesToRedact,
            @RequestParam(value = "useCategoryTags", defaultValue = "true") boolean useCategoryTags,
            @RequestParam(value = "customKeywords", required = false) String customKeywords
    ) throws IOException {
        String text = documentService.extractText(file);
        List<String> selectedValues = parseCommaSeparated(valuesToRedact);
        List<String> keywords = parseCommaSeparated(customKeywords);

        RedactionResult redactionResult = redactionService.redact(text, selectedValues, useCategoryTags, keywords);
        byte[] redactedPdf = documentService.generateRedactedPdf(redactionResult.redactedText());
        VerificationResult verification = documentService.verifyRedaction(redactedPdf, redactionResult.redactedValues());

        String outputFilename = buildOutputFilename(file.getOriginalFilename());

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + outputFilename + "\"")
                .header("X-Redacted-Count", String.valueOf(redactionResult.totalRedacted()))
                .header("X-Verified-Clean", String.valueOf(verification.verifiedClean()))
                .header("X-Leaked-Count", String.valueOf(verification.leakedValues().size()))
                .body(redactedPdf);
    }

    private List<String> parseCommaSeparated(String input) {
        if (input == null || input.isBlank()) {
            return List.of();
        }
        return Arrays.stream(input.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private String buildOutputFilename(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            return "redacted-document.pdf";
        }
        int dotIndex = originalName.lastIndexOf('.');
        String baseName = dotIndex > 0 ? originalName.substring(0, dotIndex) : originalName;
        return baseName + "-redacted.pdf";
    }
}
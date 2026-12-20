package com.privacyshield.controller;

import com.privacyshield.dto.DetectionResponse;
import com.privacyshield.dto.RedactionRequest;
import com.privacyshield.service.DetectionService;
import com.privacyshield.service.RedactionService;
import com.privacyshield.service.RedactionService.RedactionResult;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class RedactionController {

    private final DetectionService detectionService;
    private final RedactionService redactionService;

    public RedactionController(DetectionService detectionService, RedactionService redactionService) {
        this.detectionService = detectionService;
        this.redactionService = redactionService;
    }

    @PostMapping("/detect")
    public ResponseEntity<DetectionResponse> detect(@RequestBody Map<String, Object> body) {
        String text = body.get("text") == null ? "" : body.get("text").toString();

        @SuppressWarnings("unchecked")
        List<String> customKeywords = body.get("customKeywords") instanceof List<?> list
                ? (List<String>) list
                : List.of();

        DetectionResponse response = detectionService.detectSensitiveData(text, customKeywords);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/redact")
    public ResponseEntity<RedactionResult> redact(@RequestBody RedactionRequest request) {
        RedactionResult result = redactionService.redact(
                request.text(),
                request.valuesToRedact(),
                request.useCategoryTags(),
                request.customKeywords()
        );
        return ResponseEntity.ok(result);
    }
}
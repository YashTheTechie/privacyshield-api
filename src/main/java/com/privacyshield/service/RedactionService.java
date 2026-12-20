package com.privacyshield.service;

import com.privacyshield.dto.DetectedItem;
import com.privacyshield.dto.DetectionResponse;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class RedactionService {

    private final DetectionService detectionService;

    public RedactionService(DetectionService detectionService) {
        this.detectionService = detectionService;
    }

    public RedactionResult redact(String text, List<String> valuesToRedact, boolean useCategoryTags, List<String> customKeywords) {
        if (text == null || text.isBlank()) {
            return new RedactionResult("", 0, Map.of(), List.of());
        }

        DetectionResponse detection = detectionService.detectSensitiveData(text, customKeywords);
        boolean redactAll = (valuesToRedact == null || valuesToRedact.isEmpty());
        Set<String> selected = redactAll
                ? Set.of()
                : valuesToRedact.stream()
                        .filter(v -> v != null && !v.isBlank())
                        .map(String::trim)
                        .collect(Collectors.toSet());

        StringBuilder output = new StringBuilder(text);
        Map<String, Integer> redactedCounts = new LinkedHashMap<>();
        int totalRedacted = 0;

        // Replace from the end so earlier start/end indexes never shift
        List<DetectedItem> items = detection.items();
        for (int i = items.size() - 1; i >= 0; i--) {
            DetectedItem item = items.get(i);
            if (!redactAll && !selected.contains(item.value())) {
                continue;
            }
            String replacement = useCategoryTags ? item.suggestedTag() : "[REDACTED]";
            output.replace(item.startIndex(), item.endIndex(), replacement);
            redactedCounts.merge(item.category(), 1, Integer::sum);
            totalRedacted++;
        }

        List<String> redactedValues = items.stream()
                .filter(item -> redactAll || selected.contains(item.value()))
                .map(DetectedItem::value)
                .distinct()
                .toList();

        return new RedactionResult(output.toString(), totalRedacted, redactedCounts, redactedValues);
    }

    public record RedactionResult(
            String redactedText,
            int totalRedacted,
            Map<String, Integer> redactedCounts,
            List<String> redactedValues
    ) {}
}
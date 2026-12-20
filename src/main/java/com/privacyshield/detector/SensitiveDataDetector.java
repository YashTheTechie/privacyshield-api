package com.privacyshield.detector;

import com.privacyshield.dto.DetectedItem;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class SensitiveDataDetector {

    public List<DetectedItem> detect(String text, List<String> customKeywords) {
        List<DetectedItem> results = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return results;
        }

        // 1. Built-in regex patterns
        for (DetectionPattern dp : DetectionPattern.values()) {
            Matcher matcher = dp.getPattern().matcher(text);
            while (matcher.find()) {
                String value = matcher.group();
                results.add(new DetectedItem(
                        UUID.randomUUID().toString().substring(0, 8),
                        dp.getCategory(),
                        value,
                        maskValue(value),
                        dp.getTag(),
                        matcher.start(),
                        matcher.end()
                ));
            }
        }

        // 2. Custom user-defined keywords
        if (customKeywords != null) {
            for (String keyword : customKeywords) {
                if (keyword == null || keyword.isBlank()) {
                    continue;
                }
                String trimmed = keyword.trim();
                Pattern kwPattern = Pattern.compile(Pattern.quote(trimmed), Pattern.CASE_INSENSITIVE);
                Matcher matcher = kwPattern.matcher(text);
                while (matcher.find()) {
                    String value = matcher.group();
                    results.add(new DetectedItem(
                            UUID.randomUUID().toString().substring(0, 8),
                            "CUSTOM_KEYWORD",
                            value,
                            maskValue(value),
                            "[REDACTED]",
                            matcher.start(),
                            matcher.end()
                    ));
                }
            }
        }

        // Sort by position in text and remove exact overlaps (keep longer/first match)
        results.sort(Comparator.comparingInt(DetectedItem::startIndex)
                .thenComparingInt(item -> -(item.endIndex() - item.startIndex())));

        List<DetectedItem> deduplicated = new ArrayList<>();
        int lastEnd = -1;
        for (DetectedItem item : results) {
            if (item.startIndex() >= lastEnd) {
                deduplicated.add(item);
                lastEnd = item.endIndex();
            }
        }
        return deduplicated;
    }

    private String maskValue(String value) {
        if (value.length() <= 4) {
            return "*".repeat(value.length());
        }
        int visible = Math.min(2, value.length() / 4);
        return value.substring(0, visible)
                + "*".repeat(value.length() - (visible * 2))
                + value.substring(value.length() - visible);
    }
}
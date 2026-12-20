package com.privacyshield.service;

import com.privacyshield.detector.DetectionPattern;
import com.privacyshield.dto.DetectedItem;
import com.privacyshield.dto.RiskResponse;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class RiskAnalysisService {

    public RiskResponse analyze(List<DetectedItem> items) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int rawScore = 0;

        for (DetectedItem item : items) {
            counts.merge(item.category(), 1, Integer::sum);
            rawScore += getWeight(item.category());
        }

        int score = Math.min(100, rawScore);
        String level;
        String summary;

        if (score >= 60) {
            level = "HIGH";
            summary = "High privacy exposure detected. Redact sensitive identifiers before sharing.";
        } else if (score >= 25) {
            level = "MEDIUM";
            summary = "Moderate privacy exposure detected. Review flagged items carefully.";
        } else if (score > 0) {
            level = "LOW";
            summary = "Low privacy exposure detected. Minor sensitive details found.";
        } else {
            level = "SAFE";
            summary = "No predefined sensitive patterns were detected in this text.";
        }

        return new RiskResponse(score, level, summary, counts);
    }

    private int getWeight(String category) {
        if ("CUSTOM_KEYWORD".equals(category)) {
            return 10;
        }
        for (DetectionPattern dp : DetectionPattern.values()) {
            if (dp.getCategory().equals(category)) {
                return dp.getRiskWeight();
            }
        }
        return 5;
    }
}
package com.privacyshield.dto;

import java.util.List;
import java.util.Map;

public record DetectionResponse(
        int totalDetected,
        Map<String, Integer> categoryCounts,
        List<DetectedItem> items,
        RiskResponse risk
) {}
package com.privacyshield.dto;

import java.util.Map;

public record RiskResponse(
        int score,
        String level,
        String summary,
        Map<String, Integer> categoryCounts
) {}
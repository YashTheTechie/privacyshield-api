package com.privacyshield.dto;

public record DetectedItem(
        String id,
        String category,
        String value,
        String maskedValue,
        String suggestedTag,
        int startIndex,
        int endIndex
) {}
package com.privacyshield.dto;

import java.util.List;

public record RedactionRequest(
        String text,
        List<String> valuesToRedact,
        boolean useCategoryTags,
        List<String> customKeywords
) {}
package com.privacyshield.detector;

import java.util.regex.Pattern;

public enum DetectionPattern {
    EMAIL(
            "EMAIL",
            "[EMAIL]",
            15,
            Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")
    ),
    PHONE(
            "PHONE",
            "[PHONE]",
            20,
            Pattern.compile("(?<!\\d)(?:\\+91[-\\s]?|0)?[6-9]\\d{9}(?!\\d)")
    ),
    AADHAAR(
            "AADHAAR",
            "[AADHAAR]",
            35,
            Pattern.compile("(?<!\\d)\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}(?!\\d)")
    ),
    PAN(
            "PAN",
            "[PAN]",
            35,
            Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b")
    ),
    URL(
            "URL",
            "[URL]",
            5,
            Pattern.compile("\\bhttps?://[\\w.-]+(?:/[\\w./?%&=-]*)?\\b", Pattern.CASE_INSENSITIVE)
    ),
    IP_ADDRESS(
            "IP_ADDRESS",
            "[IP]",
            10,
            Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    ),
    DOB(
            "DOB",
            "[DOB]",
            15,
            Pattern.compile("\\b(?:0?[1-9]|[12]\\d|3[01])[/-](?:0?[1-9]|1[0-2])[/-](?:19|20)\\d{2}\\b")
    );

    private final String category;
    private final String tag;
    private final int riskWeight;
    private final Pattern pattern;

    DetectionPattern(String category, String tag, int riskWeight, Pattern pattern) {
        this.category = category;
        this.tag = tag;
        this.riskWeight = riskWeight;
        this.pattern = pattern;
    }

    public String getCategory() {
        return category;
    }

    public String getTag() {
        return tag;
    }

    public int getRiskWeight() {
        return riskWeight;
    }

    public Pattern getPattern() {
        return pattern;
    }
}
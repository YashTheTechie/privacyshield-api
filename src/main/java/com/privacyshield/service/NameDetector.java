package com.privacyshield.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NameDetector {

    // Matches: "Mr. Yash Kamble", "Dr. A. K. Sharma", "Ms. Priya Nair", "Shri Rajesh Verma"
    private static final Pattern HONORIFIC_PATTERN = Pattern.compile(
            "\\b(?:Mr|Mrs|Ms|Miss|Dr|Prof|Shri|Smt)\\.?\\s+([A-Z][a-z]+(?:\\s+[A-Z]\\.?)*(?:\\s+[A-Z][a-z]+){0,2})\\b"
    );

    // Matches: "Name: Yash Kamble", "Patient Name - Priya Nair", "Full Name: Rahul K Sharma"
    private static final Pattern LABELED_PATTERN = Pattern.compile(
            "(?i)\\b(?:full\\s+name|name|patient(?:\\s+name)?|applicant(?:\\s+name)?|employee(?:\\s+name)?|customer(?:\\s+name)?|holder|s/o|d/o|w/o|c/o)\\s*[:\\-]\\s*"
                    + "([A-Z][a-zA-Z]+(?:\\s+[A-Z][a-zA-Z\\.]+){0,2})"
    );

    public static List<String> findNames(String text) {
        if (text == null || text.isBlank()) return List.of();
        Set<String> found = new LinkedHashSet<>();

        Matcher m1 = HONORIFIC_PATTERN.matcher(text);
        while (m1.find()) {
            found.add(m1.group(1).trim());
        }

        Matcher m2 = LABELED_PATTERN.matcher(text);
        while (m2.find()) {
            String candidate = m2.group(1).trim();
            if (!isStopWord(candidate)) {
                found.add(candidate);
            }
        }
        return new ArrayList<>(found);
    }

    public static String maskNames(String text, String replacement) {
        if (text == null || text.isBlank()) return text;
        String out = text;
        for (String name : findNames(text)) {
            out = out.replaceAll("(?i)\\b" + Pattern.quote(name) + "\\b", replacement);
        }
        return out;
    }

    private static boolean isStopWord(String s) {
        String lower = s.toLowerCase();
        return lower.equals("email") || lower.equals("phone") || lower.equals("address")
                || lower.equals("date") || lower.equals("signature") || lower.equals("na")
                || lower.equals("not") || lower.equals("none");
    }
}
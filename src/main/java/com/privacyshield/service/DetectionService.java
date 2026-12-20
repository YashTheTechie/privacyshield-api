package com.privacyshield.service;

import com.privacyshield.detector.SensitiveDataDetector;
import com.privacyshield.dto.DetectedItem;
import com.privacyshield.dto.DetectionResponse;
import com.privacyshield.dto.RiskResponse;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DetectionService {

    private final SensitiveDataDetector detector;
    private final RiskAnalysisService riskAnalysisService;

    public DetectionService(SensitiveDataDetector detector, RiskAnalysisService riskAnalysisService) {
        this.detector = detector;
        this.riskAnalysisService = riskAnalysisService;
    }

    public DetectionResponse detectSensitiveData(String text, List<String> customKeywords) {
        List<DetectedItem> items = detector.detect(text, customKeywords);
        RiskResponse risk = riskAnalysisService.analyze(items);
        return new DetectionResponse(items.size(), risk.categoryCounts(), items, risk);
    }
}
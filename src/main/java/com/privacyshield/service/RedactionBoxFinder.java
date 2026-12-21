package com.privacyshield.service;

import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RedactionBoxFinder extends PDFTextStripper {

    public record RedactionBox(Rectangle2D rect, String matchedText, float fontSize) {}

    private final List<Pattern> patterns;
    private final Map<Integer, List<RedactionBox>> boxesByPage = new HashMap<>();

    public RedactionBoxFinder(List<Pattern> patterns) throws IOException {
        super();
        setSortByPosition(true);
        this.patterns = patterns;
    }

    @Override
    protected void writeString(String text, List<TextPosition> textPositions) throws IOException {
        int pageIndex = getCurrentPageNo() - 1;

        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                int start = matcher.start();
                int end = matcher.end() - 1;
                if (start < 0 || end >= textPositions.size() || end < start) continue;

                float minX = Float.MAX_VALUE;
                float minY = Float.MAX_VALUE;
                float maxX = Float.MIN_VALUE;
                float maxY = Float.MIN_VALUE;
                float fontSize = 10f;

                for (int i = start; i <= end; i++) {
                    TextPosition tp = textPositions.get(i);
                    float x = tp.getXDirAdj();
                    float y = tp.getYDirAdj() - tp.getHeightDir();
                    float w = tp.getWidthDirAdj();
                    float h = tp.getHeightDir();

                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x + w);
                    maxY = Math.max(maxY, y + h);
                    if (i == start && tp.getFontSizeInPt() > 0) {
                        fontSize = tp.getFontSizeInPt();
                    }
                }

                float pad = 2f;
                Rectangle2D rect = new Rectangle2D.Float(
                    minX - pad,
                    minY - pad,
                    (maxX - minX) + (pad * 2),
                    (maxY - minY) + (pad * 2)
                );

                boxesByPage
                    .computeIfAbsent(pageIndex, k -> new ArrayList<>())
                    .add(new RedactionBox(rect, matcher.group(), fontSize));
            }
        }
    }

    public Map<Integer, List<RedactionBox>> getBoxesByPage() {
        return boxesByPage;
    }
}
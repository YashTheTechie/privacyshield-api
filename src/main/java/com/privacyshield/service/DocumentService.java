package com.privacyshield.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Service
public class DocumentService {

    private static final float MARGIN = 50f;
    private static final float FONT_SIZE = 11f;
    private static final float LEADING = 15f;

    public String extractText(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded file is empty.");
        }

        String originalName = file.getOriginalFilename() == null
                ? ""
                : file.getOriginalFilename().toLowerCase();

        byte[] bytes = file.getBytes();

        if (originalName.endsWith(".pdf")) {
            return extractTextFromPdf(bytes);
        } else if (originalName.endsWith(".txt")) {
            return new String(bytes, StandardCharsets.UTF_8);
        } else {
            throw new IllegalArgumentException("Only .pdf and .txt files are supported.");
        }
    }

    public String extractTextFromPdf(byte[] pdfBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(document);
        }
    }

    /**
     * Builds a brand-new PDF from redacted text only, so no original
     * hidden text layer or metadata from the uploaded PDF carries over.
     */
    public byte[] generateRedactedPdf(String redactedText) throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {

            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDRectangle pageSize = PDRectangle.A4;
            float maxWidth = pageSize.getWidth() - (2 * MARGIN);
            float startY = pageSize.getHeight() - MARGIN;

            List<String> lines = wrapText(redactedText == null ? "" : redactedText, font, FONT_SIZE, maxWidth);
            if (lines.isEmpty()) {
                lines.add("");
            }

            PDPage page = new PDPage(pageSize);
            document.addPage(page);
            PDPageContentStream content = new PDPageContentStream(document, page);
            content.beginText();
            content.setFont(font, FONT_SIZE);
            content.setLeading(LEADING);
            content.newLineAtOffset(MARGIN, startY);

            float currentY = startY;
            for (String line : lines) {
                if (currentY <= MARGIN) {
                    content.endText();
                    content.close();

                    page = new PDPage(pageSize);
                    document.addPage(page);
                    content = new PDPageContentStream(document, page);
                    content.beginText();
                    content.setFont(font, FONT_SIZE);
                    content.setLeading(LEADING);
                    content.newLineAtOffset(MARGIN, startY);
                    currentY = startY;
                }
                content.showText(line);
                content.newLine();
                currentY -= LEADING;
            }

            content.endText();
            content.close();

            document.save(outputStream);
            return outputStream.toByteArray();
        }
    }

    /**
     * Re-extracts text from the generated PDF bytes and checks whether
     * any redacted original value can still be found inside it.
     */
    public VerificationResult verifyRedaction(byte[] redactedPdfBytes, List<String> redactedValues) throws IOException {
        String extracted = extractTextFromPdf(redactedPdfBytes);
        String normalizedExtracted = extracted.toLowerCase();

        List<String> leakedValues = new ArrayList<>();
        if (redactedValues != null) {
            for (String value : redactedValues) {
                if (value == null || value.isBlank()) {
                    continue;
                }
                if (normalizedExtracted.contains(value.trim().toLowerCase())) {
                    leakedValues.add(value);
                }
            }
        }

        return new VerificationResult(leakedValues.isEmpty(), leakedValues);
    }

    private List<String> wrapText(String text, PDType1Font font, float fontSize, float maxWidth) throws IOException {
        List<String> wrappedLines = new ArrayList<>();
        String sanitized = sanitizeForPdf(text);

        for (String paragraph : sanitized.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                wrappedLines.add("");
                continue;
            }

            StringBuilder currentLine = new StringBuilder();
            for (String word : paragraph.split(" ")) {
                String candidate = currentLine.isEmpty() ? word : currentLine + " " + word;
                float textWidth = (font.getStringWidth(candidate) / 1000f) * fontSize;
                if (textWidth <= maxWidth) {
                    currentLine.setLength(0);
                    currentLine.append(candidate);
                } else {
                    if (!currentLine.isEmpty()) {
                        wrappedLines.add(currentLine.toString());
                    }
                    currentLine.setLength(0);
                    currentLine.append(word);
                }
            }
            if (!currentLine.isEmpty()) {
                wrappedLines.add(currentLine.toString());
            }
        }
        return wrappedLines;
    }

    private String sanitizeForPdf(String input) {
        String cleaned = input.replace("\r", "").replace("\t", "    ");
        StringBuilder sb = new StringBuilder(cleaned.length());
        for (char c : cleaned.toCharArray()) {
            if (c == '\n' || (c >= 32 && c <= 126)) {
                sb.append(c);
            } else {
                sb.append('?');
            }
        }
        return sb.toString();
    }

    public record VerificationResult(boolean verifiedClean, List<String> leakedValues) {}
}
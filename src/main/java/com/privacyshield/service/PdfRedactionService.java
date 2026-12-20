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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Service
public class PdfRedactionService {

    public String extractText(byte[] pdfBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(document);
        }
    }

    public byte[] createCleanRedactedPdf(String redactedText) throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            float fontSize = 11f;
            float leading = 14.5f;
            float margin = 50f;
            float maxWidth = PDRectangle.A4.getWidth() - 2 * margin;
            float yStart = PDRectangle.A4.getHeight() - margin;

            List<String> lines = wrapText(redactedText, font, fontSize, maxWidth);

            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDPageContentStream content = new PDPageContentStream(document, page);
            content.beginText();
            content.setFont(font, fontSize);
            content.newLineAtOffset(margin, yStart);

            float currentY = yStart;
            for (String line : lines) {
                if (currentY <= margin + leading) {
                    content.endText();
                    content.close();

                    page = new PDPage(PDRectangle.A4);
                    document.addPage(page);
                    content = new PDPageContentStream(document, page);
                    content.beginText();
                    content.setFont(font, fontSize);
                    content.newLineAtOffset(margin, yStart);
                    currentY = yStart;
                }
                content.showText(sanitizeForPdf(line));
                content.newLineAtOffset(0, -leading);
                currentY -= leading;
            }

            content.endText();
            content.close();
            document.save(out);
            return out.toByteArray();
        }
    }

    public List<String> findLeakedValues(byte[] redactedPdfBytes, List<String> originalValues) throws IOException {
        String extracted = extractText(redactedPdfBytes);
        List<String> leaked = new ArrayList<>();
        for (String val : originalValues) {
            if (val != null && !val.isBlank() && extracted.contains(val.trim())) {
                leaked.add(val.trim());
            }
        }
        return leaked;
    }

    private String sanitizeForPdf(String text) {
        return text.replaceAll("[^\\x20-\\x7E]", " ");
    }

    private List<String> wrapText(String text, PDType1Font font, float fontSize, float maxWidth) throws IOException {
        List<String> result = new ArrayList<>();
        String[] paragraphs = text.replace("\r\n", "\n").split("\n", -1);
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                result.add("");
                continue;
            }
            String[] words = paragraph.split(" ");
            StringBuilder currentLine = new StringBuilder();
            for (String word : words) {
                String test = currentLine.isEmpty() ? word : currentLine + " " + word;
                float width = font.getStringWidth(sanitizeForPdf(test)) / 1000 * fontSize;
                if (width > maxWidth && !currentLine.isEmpty()) {
                    result.add(currentLine.toString());
                    currentLine = new StringBuilder(word);
                } else {
                    currentLine = new StringBuilder(test);
                }
            }
            if (!currentLine.isEmpty()) {
                result.add(currentLine.toString());
            }
        }
        return result;
    }
}
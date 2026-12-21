package com.privacyshield.service;

import com.privacyshield.service.RedactionBoxFinder.RedactionBox;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class PdfRedactionService {

    public record ManualBox(int page, double x, double y, double width, double height) {}

    public String extractText(byte[] pdfBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            return stripper.getText(document);
        }
    }

    public byte[] redactPdfPreservingLayout(byte[] inputPdfBytes, List<String> customKeywords) throws IOException {
        float dpi = 200f;
        float scale = dpi / 72f;
        List<Pattern> patterns = buildPatterns(customKeywords);

        try (PDDocument original = Loader.loadPDF(inputPdfBytes);
             PDDocument output = new PDDocument();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {

            RedactionBoxFinder finder = new RedactionBoxFinder(patterns);
            finder.getText(original);
            Map<Integer, List<RedactionBox>> boxesByPage = finder.getBoxesByPage();

            PDFRenderer renderer = new PDFRenderer(original);

            for (int pageIndex = 0; pageIndex < original.getNumberOfPages(); pageIndex++) {
                BufferedImage pageImage = renderer.renderImageWithDPI(pageIndex, dpi, ImageType.RGB);
                Graphics2D g2d = pageImage.createGraphics();
                g2d.setColor(Color.BLACK);

                List<RedactionBox> boxes = boxesByPage.getOrDefault(pageIndex, Collections.emptyList());
                for (RedactionBox item : boxes) {
                    Rectangle2D box = item.rect();
                    int x = (int) Math.floor(box.getX() * scale);
                    int y = (int) Math.floor(box.getY() * scale);
                    int w = (int) Math.ceil(box.getWidth() * scale);
                    int h = (int) Math.ceil(box.getHeight() * scale);
                    g2d.fillRect(x, y, w, h);
                }
                g2d.dispose();

                PDRectangle originalSize = original.getPage(pageIndex).getMediaBox();
                PDPage newPage = new PDPage(originalSize);
                output.addPage(newPage);

                PDImageXObject pdImage = LosslessFactory.createFromImage(output, pageImage);
                try (PDPageContentStream cs = new PDPageContentStream(output, newPage)) {
                    cs.drawImage(pdImage, 0, 0, originalSize.getWidth(), originalSize.getHeight());
                }
            }

            output.save(baos);
            return baos.toByteArray();
        }
    }

    public byte[] redactManualBoxes(byte[] fileBytes, String fileName, String boxesJson) throws IOException {
        List<ManualBox> allBoxes = parseManualBoxes(boxesJson);
        boolean isPdf = fileName != null && fileName.toLowerCase().endsWith(".pdf");

        try (PDDocument output = new PDDocument();
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {

            if (isPdf) {
                float dpi = 200f;
                try (PDDocument original = Loader.loadPDF(fileBytes)) {
                    PDFRenderer renderer = new PDFRenderer(original);
                    for (int pageIndex = 0; pageIndex < original.getNumberOfPages(); pageIndex++) {
                        BufferedImage pageImage = renderer.renderImageWithDPI(pageIndex, dpi, ImageType.RGB);
                        drawBlackBoxes(pageImage, allBoxes, pageIndex);

                        PDRectangle originalSize = original.getPage(pageIndex).getMediaBox();
                        PDPage newPage = new PDPage(originalSize);
                        output.addPage(newPage);

                        PDImageXObject pdImage = LosslessFactory.createFromImage(output, pageImage);
                        try (PDPageContentStream cs = new PDPageContentStream(output, newPage)) {
                            cs.drawImage(pdImage, 0, 0, originalSize.getWidth(), originalSize.getHeight());
                        }
                    }
                }
            } else {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(fileBytes));
                if (image == null) {
                    throw new IOException("Unsupported image format. Please upload PNG or JPG.");
                }
                drawBlackBoxes(image, allBoxes, 0);

                PDRectangle pageSize = new PDRectangle(image.getWidth(), image.getHeight());
                PDPage newPage = new PDPage(pageSize);
                output.addPage(newPage);

                PDImageXObject pdImage = LosslessFactory.createFromImage(output, image);
                try (PDPageContentStream cs = new PDPageContentStream(output, newPage)) {
                    cs.drawImage(pdImage, 0, 0, pageSize.getWidth(), pageSize.getHeight());
                }
            }

            output.save(baos);
            return baos.toByteArray();
        }
    }

    private void drawBlackBoxes(BufferedImage image, List<ManualBox> allBoxes, int pageIndex) {
        Graphics2D g2d = image.createGraphics();
        g2d.setColor(Color.BLACK);
        int imgW = image.getWidth();
        int imgH = image.getHeight();

        for (ManualBox b : allBoxes) {
            if (b.page() != pageIndex) continue;
            int x = (int) Math.round(b.x() * imgW);
            int y = (int) Math.round(b.y() * imgH);
            int w = (int) Math.round(b.width() * imgW);
            int h = (int) Math.round(b.height() * imgH);
            g2d.fillRect(x, y, w, h);
        }
        g2d.dispose();
    }

    private List<Pattern> buildPatterns(List<String> customKeywords) {
        List<Pattern> patterns = new ArrayList<>(List.of(
            Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"),
            Pattern.compile("(?:\\+91[-\\s]?)?[6-9]\\d{9}\\b"),
            Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b"),
            Pattern.compile("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}\\b"),
            Pattern.compile("\\b\\d{2}[-/]\\d{2}[-/]\\d{4}\\b"),
            Pattern.compile("https?://\\S+")
        ));

        if (customKeywords != null) {
            for (String kw : customKeywords) {
                if (kw != null && !kw.isBlank()) {
                    patterns.add(Pattern.compile(Pattern.quote(kw.trim()), Pattern.CASE_INSENSITIVE));
                }
            }
        }
        return patterns;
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

    private List<ManualBox> parseManualBoxes(String json) {
        List<ManualBox> list = new ArrayList<>();
        if (json == null || json.isBlank()) return list;
        Pattern objPattern = Pattern.compile("\\{[^}]*\\}");
        java.util.regex.Matcher om = objPattern.matcher(json);
        while (om.find()) {
            String obj = om.group();
            int page = (int) extractJsonNumber(obj, "page");
            double x = extractJsonNumber(obj, "x");
            double y = extractJsonNumber(obj, "y");
            double width = extractJsonNumber(obj, "width");
            double height = extractJsonNumber(obj, "height");
            list.add(new ManualBox(page, x, y, width, height));
        }
        return list;
    }

    private double extractJsonNumber(String obj, String key) {
        Pattern p = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)");
        java.util.regex.Matcher m = p.matcher(obj);
        return m.find() ? Double.parseDouble(m.group(1)) : 0.0;
    }
}

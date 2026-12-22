package com.privacyshield.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.privacyshield.service.RedactionBoxFinder.RedactionBox;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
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
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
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
        return redactPdfPreservingLayout(inputPdfBytes, customKeywords, Collections.emptySet(), "REDACTED");
    }

    public byte[] redactPdfPreservingLayout(byte[] inputPdfBytes, List<String> customKeywords, Set<String> excludedTypes) throws IOException {
        return redactPdfPreservingLayout(inputPdfBytes, customKeywords, excludedTypes, "REDACTED");
    }

    public byte[] redactPdfPreservingLayout(byte[] inputPdfBytes,
                                            List<String> customKeywords,
                                            Set<String> excludedTypes,
                                            String format) throws IOException {
        float dpi = 200f;
        float scale = dpi / 72f;

        Set<String> excluded = new HashSet<>();
        if (excludedTypes != null) {
            for (String type : excludedTypes) {
                if (type != null && !type.isBlank()) {
                    excluded.add(type.trim().toUpperCase(Locale.ROOT));
                }
            }
        }

        List<Pattern> patterns = buildPatterns(customKeywords, excluded);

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

                List<RedactionBox> boxes = boxesByPage.getOrDefault(pageIndex, Collections.emptyList());
                for (RedactionBox item : boxes) {
                    String matched = item.matchedText() == null ? "" : item.matchedText().trim();
                    if (matched.matches("(?:\\d[ -]*?){13,16}") && !passesLuhn(matched)) continue;
                    if (matched.matches("\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}") && !Verhoeff.isValidAadhaar(matched)) continue;

                    String category = classifyMatch(matched);
                    if (excluded.contains(category)) continue;

                    Rectangle2D box = item.rect();
                    int x = (int) Math.floor(box.getX() * scale);
                    int y = (int) Math.floor(box.getY() * scale);
                    int w = (int) Math.ceil(box.getWidth() * scale);
                    int h = (int) Math.ceil(box.getHeight() * scale);

                    drawRedactionBox(g2d, x, y, w, h, category, matched, format);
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

            stripPdfMetadata(output);
            output.save(baos);
            return baos.toByteArray();
        }
    }

    private void drawRedactionBox(Graphics2D g2d, int x, int y, int w, int h,
                                  String category, String matched, String format) {
        int padX = 2;
        int padY = 4;
        int bx = Math.max(0, x - padX);
        int by = Math.max(0, y - padY);
        int bw = w + padX * 2;
        int bh = h + padY * 2;

        // CATEGORY mode: solid black bar only (no text inside)
        if ("CATEGORY".equalsIgnoreCase(format)) {
            g2d.setColor(Color.BLACK);
            g2d.fillRect(bx, by, bw, bh);
            return;
        }

        // PARTIAL and Uniform (REDACTED) modes: white background + black text
        g2d.setColor(Color.WHITE);
        g2d.fillRect(bx, by, bw, bh);

        String label = formatReplacement(category, matched, format);
        if (label.isEmpty() || bw <= 4 || bh <= 4) return;

        Shape oldClip = g2d.getClip();
        g2d.clipRect(bx, by, bw, bh);
        g2d.setColor(Color.BLACK);

        int fontSize = Math.max(9, (int) Math.floor(h * 0.85));
        Font font = new Font("SansSerif", Font.PLAIN, fontSize);
        g2d.setFont(font);
        FontMetrics fm = g2d.getFontMetrics();

        while (fontSize > 7 && fm.stringWidth(label) > Math.max(10, bw - 4)) {
            fontSize--;
            font = new Font("SansSerif", Font.PLAIN, fontSize);
            g2d.setFont(font);
            fm = g2d.getFontMetrics();
        }

        int textX = bx + 2;
        int textY = by + ((bh - fm.getHeight()) / 2) + fm.getAscent();
        g2d.drawString(label, textX, textY);
        g2d.setClip(oldClip);
    }

    private String formatReplacement(String category, String value, String format) {
        if ("PARTIAL".equalsIgnoreCase(format)) {
            return maskPartial(category, value);
        }
        if ("CATEGORY".equalsIgnoreCase(format)) {
            return "[" + category + "]";
        }
        return "******";
    }

    private String maskPartial(String category, String value) {
        if (value == null || value.isBlank()) return "******";

        if ("EMAIL".equals(category) || "UPI".equals(category)) {
            int at = value.indexOf('@');
            if (at <= 1) return "X***" + (at >= 0 ? value.substring(at) : "");
            return value.charAt(0) + "***" + value.substring(at);
        }

        if ("NAME".equals(category)) {
            String[] parts = value.trim().split("\\s+");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(' ');
                String p = parts[i];
                sb.append(p.length() <= 1 ? p + "*" : p.charAt(0) + "***");
            }
            return sb.toString();
        }

        String digits = value.replaceAll("\\D", "");
        if ("PHONE".equals(category)) {
            return digits.length() < 4 ? "XXXXXX" : "XXXXXX" + digits.substring(digits.length() - 4);
        }
        if ("AADHAAR".equals(category)) {
            return digits.length() < 4 ? "XXXX XXXX XXXX" : "XXXX XXXX " + digits.substring(digits.length() - 4);
        }
        if ("CARD".equals(category)) {
            return digits.length() < 4 ? "XXXX XXXX XXXX XXXX" : "XXXX XXXX XXXX " + digits.substring(digits.length() - 4);
        }
        if ("PAN".equals(category) || "IFSC".equals(category)) {
            return value.length() < 4 ? "XXXXXX****" : "XXXXXX" + value.substring(value.length() - 4);
        }

        return "******";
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

            stripPdfMetadata(output);
            output.save(baos);
            return baos.toByteArray();
        }
    }

    public List<Map<String, Object>> detectNormalizedBoxes(byte[] pdfBytes, List<String> customKeywords) throws IOException {
        List<Pattern> patterns = buildPatterns(customKeywords, Collections.emptySet());
        List<Map<String, Object>> result = new ArrayList<>();

        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            RedactionBoxFinder finder = new RedactionBoxFinder(patterns);
            finder.getText(doc);
            Map<Integer, List<RedactionBox>> byPage = finder.getBoxesByPage();

            for (int pageIndex = 0; pageIndex < doc.getNumberOfPages(); pageIndex++) {
                PDRectangle mediaBox = doc.getPage(pageIndex).getMediaBox();
                float pw = mediaBox.getWidth();
                float ph = mediaBox.getHeight();

                for (RedactionBox item : byPage.getOrDefault(pageIndex, Collections.emptyList())) {
                    String matched = item.matchedText() == null ? "" : item.matchedText().trim();
                    if (matched.matches("(?:\\d[ -]*?){13,16}") && !passesLuhn(matched)) continue;
                    if (matched.matches("\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}") && !Verhoeff.isValidAadhaar(matched)) continue;

                    Rectangle2D r = item.rect();
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("page", pageIndex);
                    m.put("x", Math.max(0, r.getX() / pw));
                    m.put("y", Math.max(0, r.getY() / ph));
                    m.put("width", Math.min(1, r.getWidth() / pw));
                    m.put("height", Math.min(1, r.getHeight() / ph));
                    m.put("label", classifyMatch(matched));
                    result.add(m);
                }
            }
        }
        return result;
    }

    public void stripPdfMetadata(PDDocument doc) {
        PDDocumentInformation info = new PDDocumentInformation();
        info.setTitle("Redacted Document");
        info.setAuthor("");
        info.setSubject("");
        info.setKeywords("");
        info.setCreator("PrivacyShield");
        info.setProducer("PrivacyShield Sanitizer");
        doc.setDocumentInformation(info);
        doc.getDocumentCatalog().setMetadata(null);
    }

    public String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public byte[] createRedactionCertificatePdf(String fileName, int boxCount, String sha256Hash) throws IOException {
        String timestamp = Instant.now().toString();
        String text = String.join("\n",
            "PRIVACYSHIELD REDACTION CERTIFICATE",
            "===================================",
            "",
            "Status           : SANITIZED & METADATA STRIPPED",
            "Original File    : " + fileName,
            "Regions Redacted : " + boxCount,
            "Timestamp (UTC)  : " + timestamp,
            "SHA-256 Digest   : " + sha256Hash,
            "",
            "Verification Notes:",
            "- Pages were rasterized and flattened to remove underlying text streams.",
            "- Document metadata (author, creator, timestamps, XMP) was stripped.",
            "- EXIF/camera metadata is discarded when images are re-encoded.",
            "- Scan the QR code below to inspect the SHA-256 digest and metadata."
        );

        String qrPayload = "PrivacyShield|File=" + fileName
                + "|Boxes=" + boxCount
                + "|Time=" + timestamp
                + "|SHA256=" + sha256Hash;

        byte[] pdf = createCleanRedactedPdf(text);
        try (PDDocument doc = Loader.loadPDF(pdf);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            PDPage page = doc.getPage(0);
            BufferedImage qrImage = generateQrCodeImage(qrPayload, 180);
            PDImageXObject pdQr = LosslessFactory.createFromImage(doc, qrImage);

            try (PDPageContentStream cs = new PDPageContentStream(
                    doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                cs.drawImage(pdQr, 50f, 360f, 140f, 140f);
            }

            stripPdfMetadata(doc);
            doc.save(out);
            return out.toByteArray();
        }
    }

    private BufferedImage generateQrCodeImage(String text, int size) throws IOException {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(text, BarcodeFormat.QR_CODE, size, size);
            return MatrixToImageWriter.toBufferedImage(matrix);
        } catch (WriterException e) {
            throw new IOException("Failed to generate QR code for certificate", e);
        }
    }

    public boolean passesLuhn(String candidate) {
        String digits = candidate.replaceAll("\\D", "");
        if (digits.length() < 13 || digits.length() > 19) return false;
        int sum = 0;
        boolean alt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int n = digits.charAt(i) - '0';
            if (alt) {
                n *= 2;
                if (n > 9) n -= 9;
            }
            sum += n;
            alt = !alt;
        }
        return sum % 10 == 0;
    }

    private String classifyMatch(String val) {
        if (val.matches("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}")) return "EMAIL";
        if (val.matches("[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}")) return "UPI";
        if (val.matches("\\b[A-Z]{4}0[A-Z0-9]{6}\\b")) return "IFSC";
        if (val.matches("\\b[A-Z]{5}\\d{4}[A-Z]\\b")) return "PAN";
        if (val.matches("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}\\b")) return "AADHAAR";
        if (val.matches("(?:\\+91[-\\s]?)?[6-9]\\d{9}\\b")) return "PHONE";
        if (val.matches("(?:\\d[ -]*?){13,16}")) return "CARD";
        return "PII";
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

    private List<Pattern> buildPatterns(List<String> customKeywords, Set<String> excludedTypes) {
        Set<String> excluded = excludedTypes == null ? Collections.emptySet() : excludedTypes;
        Map<String, Pattern> categorized = new LinkedHashMap<>();
        categorized.put("EMAIL", Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"));
        categorized.put("PHONE", Pattern.compile("(?:\\+91[-\\s]?)?[6-9]\\d{9}\\b"));
        categorized.put("PAN", Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b"));
        categorized.put("AADHAAR", Pattern.compile("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}\\b"));
        categorized.put("DOB", Pattern.compile("\\b\\d{2}[-/]\\d{2}[-/]\\d{4}\\b"));
        categorized.put("URL", Pattern.compile("https?://\\S+"));
        categorized.put("UPI", Pattern.compile("\\b[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}\\b"));
        categorized.put("IFSC", Pattern.compile("\\b[A-Z]{4}0[A-Z0-9]{6}\\b"));
        categorized.put("PASSPORT", Pattern.compile("\\b[A-PR-WYa-pr-wy][1-9]\\d\\s?\\d{4}[1-9]\\b"));
        categorized.put("CARD", Pattern.compile("\\b(?:\\d[ -]*?){13,16}\\b"));

        List<Pattern> patterns = new ArrayList<>();
        for (Map.Entry<String, Pattern> entry : categorized.entrySet()) {
            if (!excluded.contains(entry.getKey())) {
                patterns.add(entry.getValue());
            }
        }

        if (customKeywords != null && !excluded.contains("KEYWORD")) {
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
            stripPdfMetadata(document);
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
        Matcher om = Pattern.compile("\\{[^}]*\\}").matcher(json);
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
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(obj);
        return m.find() ? Double.parseDouble(m.group(1)) : 0.0;
    }
}

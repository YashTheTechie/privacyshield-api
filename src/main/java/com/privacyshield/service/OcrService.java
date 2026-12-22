package com.privacyshield.service;

import net.sourceforge.tess4j.ITessAPI;
import net.sourceforge.tess4j.ITesseract;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.Word;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class OcrService {

    private static final Map<String, Pattern> PATTERNS = Map.of(
            "CARD", Pattern.compile("\\b(?:\\d[ -]*?){13,16}\\b"),
            "EMAIL", Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}"),
            "UPI", Pattern.compile("\\b[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}(?!\\.[a-zA-Z])\\b"),
            "IFSC", Pattern.compile("\\b[A-Z]{4}[0O][A-Z0-9]{6}\\b"),
            "PHONE", Pattern.compile("(?:\\+91[-\\s]?)?[6-9]\\d{9}\\b"),
            "PAN", Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b"),
            "AADHAAR", Pattern.compile("(?<!\\d[\\s-]?)\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}(?![\\s-]?\\d)"),
            "NAME_HONORIFIC", Pattern.compile("\\b(?:Mr|Mrs|Ms|Miss|Dr|Prof|Shri|Smt)\\.?\\s+([A-Z][a-z]+(?:\\s+[A-Z]\\.?)*(?:\\s+[A-Z][a-z]+){0,2})\\b"),
            "NAME_LABELED", Pattern.compile("(?i)\\b(?:full\\s+name|name|patient(?:\\s+name)?|applicant(?:\\s+name)?|employee(?:\\s+name)?|customer(?:\\s+name)?|holder|s/o|d/o|w/o|c/o)\\s*[:\\-]\\s*([A-Z][a-zA-Z]+(?:\\s+[A-Z][a-zA-Z\\.]+){0,2})")
    );

    private static final Set<String> NAME_STOP_WORDS = Set.of(
            "email", "phone", "mobile", "address", "date", "signature",
            "na", "not", "none", "null", "unknown", "pan", "aadhaar"
    );

    private ITesseract createTesseract() {
        Tesseract tesseract = new Tesseract();
        String envTessData = System.getenv("TESSDATA_PREFIX");
        File localData = new File("tessdata");
        File linuxData = new File("/usr/share/tesseract-ocr/5/tessdata");

        if (envTessData != null && !envTessData.isBlank() && new File(envTessData).isDirectory()) {
            tesseract.setDatapath(envTessData);
        } else if (localData.exists() && localData.isDirectory()) {
            tesseract.setDatapath(localData.getAbsolutePath());
        } else if (linuxData.exists() && linuxData.isDirectory()) {
            tesseract.setDatapath(linuxData.getAbsolutePath());
        } else {
            tesseract.setDatapath("C:\\Program Files\\Tesseract-OCR\\tessdata");
        }

        tesseract.setLanguage("eng");
        tesseract.setPageSegMode(ITessAPI.TessPageSegMode.PSM_SPARSE_TEXT);
        return tesseract;
    }

    public List<Map<String, Object>> detectBoxesInImage(byte[] imageBytes) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
        if (image == null) {
            throw new IOException("Unsupported image format. Please upload PNG or JPG.");
        }
        return detectBoxesOnBufferedImage(image, 0);
    }

    public List<Map<String, Object>> detectBoxesInScannedPdf(byte[] pdfBytes) throws IOException {
        List<Map<String, Object>> allBoxes = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFRenderer renderer = new PDFRenderer(doc);
            for (int pageIndex = 0; pageIndex < doc.getNumberOfPages(); pageIndex++) {
                BufferedImage img = renderer.renderImageWithDPI(pageIndex, 200f, ImageType.RGB);
                allBoxes.addAll(detectBoxesOnBufferedImage(img, pageIndex));
            }
        }
        return allBoxes;
    }

    private List<Map<String, Object>> detectBoxesOnBufferedImage(BufferedImage image, int pageIndex) {
        ITesseract tesseract = createTesseract();
        List<Map<String, Object>> boxes = new ArrayList<>();
        int imgW = image.getWidth();
        int imgH = image.getHeight();

        List<Word> words = tesseract.getWords(image, ITessAPI.TessPageIteratorLevel.RIL_WORD);
        if (words == null || words.isEmpty()) return boxes;

        List<Word> validWords = new ArrayList<>();
        for (Word w : words) {
            if (w != null && w.getText() != null && !w.getText().isBlank() && w.getBoundingBox() != null) {
                validWords.add(w);
            }
        }
        validWords.sort(Comparator.comparingInt((Word w) -> w.getBoundingBox().y)
                .thenComparingInt(w -> w.getBoundingBox().x));

        List<List<Word>> rows = new ArrayList<>();
        for (Word w : validWords) {
            Rectangle r = w.getBoundingBox();
            int midY = r.y + r.height / 2;
            List<Word> targetRow = null;
            for (List<Word> row : rows) {
                Rectangle ref = row.get(0).getBoundingBox();
                int refMidY = ref.y + ref.height / 2;
                int tol = Math.max(8, Math.min(ref.height, r.height) / 2);
                if (Math.abs(midY - refMidY) <= tol) {
                    targetRow = row;
                    break;
                }
            }
            if (targetRow == null) {
                targetRow = new ArrayList<>();
                rows.add(targetRow);
            }
            targetRow.add(w);
        }

        int padX = 4;
        int padY = 2;

        for (List<Word> row : rows) {
            row.sort(Comparator.comparingInt(w -> w.getBoundingBox().x));

            StringBuilder lineBuilder = new StringBuilder();
            List<int[]> spans = new ArrayList<>();
            for (int i = 0; i < row.size(); i++) {
                String token = row.get(i).getText().trim();
                if (i > 0) {
                    String prev = row.get(i - 1).getText().trim();
                    boolean joinTight = prev.endsWith(".") || prev.endsWith("@")
                            || token.startsWith(".") || token.startsWith("@");
                    if (!joinTight) lineBuilder.append(' ');
                }
                int start = lineBuilder.length();
                lineBuilder.append(token);
                int end = lineBuilder.length();
                spans.add(new int[]{start, end});
            }
            String lineText = lineBuilder.toString();

            for (Map.Entry<String, Pattern> entry : PATTERNS.entrySet()) {
                String rawLabel = entry.getKey();
                boolean isNamePattern = rawLabel.startsWith("NAME_");
                String label = isNamePattern ? "NAME" : rawLabel;

                Matcher m = entry.getValue().matcher(lineText);
                while (m.find()) {
                    String matched = (isNamePattern ? m.group(1) : m.group()).trim();
                    if (isNamePattern && NAME_STOP_WORDS.contains(matched.toLowerCase())) continue;
                    if ("AADHAAR".equals(label) && !Verhoeff.isValidAadhaar(matched)) continue;
                    if ("CARD".equals(label) && !passesLuhn(matched)) continue;

                    int matchStart = isNamePattern ? m.start(1) : m.start();
                    int matchEnd = isNamePattern ? m.end(1) : m.end();

                    Rectangle union = null;
                    for (int i = 0; i < row.size(); i++) {
                        int[] sp = spans.get(i);
                        if (sp[1] > matchStart && sp[0] < matchEnd) {
                            Rectangle wr = row.get(i).getBoundingBox();
                            union = (union == null) ? new Rectangle(wr) : union.union(wr);
                        }
                    }
                    if (union == null) continue;

                    double x = Math.max(0, union.x - padX);
                    double y = Math.max(0, union.y - padY);
                    double w = Math.min(imgW - x, union.width + padX * 2);
                    double h = Math.min(imgH - y, union.height + padY * 2);

                    Map<String, Object> box = new LinkedHashMap<>();
                    box.put("page", pageIndex);
                    box.put("x", x / imgW);
                    box.put("y", y / imgH);
                    box.put("width", w / imgW);
                    box.put("height", h / imgH);
                    box.put("label", label);
                    boxes.add(box);
                }
            }
        }
        return boxes;
    }

    private boolean passesLuhn(String candidate) {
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
}

package com.tmsone.platform.intake;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class DocumentIntakeExtract {
    static final int MAX_PAGES = 8;
    private static final int MAX_LINES_PER_PAGE = 450;
    private static final int MAX_LINE_CHARS = 760;
    private static final int MAX_PIXELS = 16_000_000;
    private static final int MAX_OCR_PAGES = 3;
    private static final int MAX_OCR_OUTPUT = 512 * 1024;
    private final Semaphore workers = new Semaphore(2);

    record SourceFile(String filename,String mediaType,byte[] bytes) {}
    record Line(int page,String text,String method,int confidence) {}
    record Word(float left,String text) {}
    record TextRow(int page,List<Word> words) {
        String column(float left,float right) {
            var text = new StringBuilder();
            for (var word : words) {
                if (word.left() < left || word.left() >= right) continue;
                if (!text.isEmpty()) text.append(' ');
                text.append(word.text());
            }
            return safeLine(text.toString());
        }
    }
    record Pages(int count,List<Line> lines,int unreadPages,List<TextRow> layout) {}

    Pages read(SourceFile source) {
        if (!workers.tryAcquire()) throw busy();
        try {
            if ("application/pdf".equals(source.mediaType())) return pdf(source.bytes());
            var image = image(source.bytes());
            List<Line> lines = ocr(image,1);
            return new Pages(1,lines,lines.isEmpty() ? 1 : 0,List.of());
        } catch (IOException failure) {
            throw bad("The uploaded file could not be read. Check the file format and remove PDF protection.");
        } finally {
            workers.release();
        }
    }

    byte[] preview(SourceFile source,int page) {
        if (!workers.tryAcquire()) throw busy();
        try {
            BufferedImage image;
            if ("application/pdf".equals(source.mediaType())) {
                try (var document = Loader.loadPDF(source.bytes())) {
                    if (page < 1 || page > document.getNumberOfPages()) throw bad("Choose a page from this document.");
                    image = render(document,page,1250);
                }
            } else {
                if (page != 1) throw bad("Choose page 1 for an image.");
                image = fit(image(source.bytes()),1250);
            }
            try (var bytes = new ByteArrayOutputStream()) {
                if (!ImageIO.write(image,"png",bytes)) throw new IOException("PNG rendering unavailable");
                return bytes.toByteArray();
            }
        } catch (IOException failure) {
            throw bad("The page preview could not be rendered.");
        } finally {
            workers.release();
        }
    }

    private Pages pdf(byte[] bytes) throws IOException {
        try (var document = Loader.loadPDF(bytes)) {
            int count = document.getNumberOfPages();
            if (count < 1 || count > MAX_PAGES) throw bad("Upload a PDF containing between one and eight pages.");
            var text = new PositionedText();
            text.setSortByPosition(true);
            var lines = new ArrayList<Line>();
            var layout = new ArrayList<TextRow>();
            int unread = 0;
            int scanned = 0;
            for (int page = 1; page <= count; page++) {
                text.setStartPage(page);
                text.setEndPage(page);
                text.reset(page);
                String source = text.getText(document);
                int currentPage = page;
                List<Line> pageLines = source.lines().limit(MAX_LINES_PER_PAGE)
                    .map(DocumentIntakeExtract::safeLine).filter(value -> !value.isEmpty())
                    .map(value -> new Line(currentPage,value,"PDF_TEXT",100)).toList();
                if (pageLines.stream().mapToInt(line -> line.text().length()).sum() < 18
                        && scanned < MAX_OCR_PAGES) {
                    scanned++;
                    List<Line> recognized = ocr(render(document,page,2250),page);
                    if (!recognized.isEmpty()) pageLines = recognized;
                }
                if (pageLines.isEmpty()) unread++;
                lines.addAll(pageLines);
                layout.addAll(text.rows());
            }
            return new Pages(count,List.copyOf(lines),unread,List.copyOf(layout));
        }
    }

    // Keep word positions so adjacent party blocks on the same row remain independent.
    private static final class PositionedText extends PDFTextStripper {
        private static final float COLUMN_GAP = 12f;
        private final List<TextRow> rows = new ArrayList<>();
        private final List<Word> words = new ArrayList<>();
        private int page;
        private int length;

        private PositionedText() throws IOException { }

        void reset(int currentPage) {
            rows.clear();
            words.clear();
            page = currentPage;
            length = 0;
        }

        List<TextRow> rows() {
            finishRow();
            return rows;
        }

        @Override
        protected void writeString(String text,List<TextPosition> positions) throws IOException {
            super.writeString(text,positions);
            if (text.isBlank() || positions.isEmpty() || rows.size() >= MAX_LINES_PER_PAGE || length >= MAX_LINE_CHARS) return;
            float left = positions.getFirst().getXDirAdj();
            int start = 0;
            for (int index=1; index<positions.size(); index++) {
                var previous = positions.get(index-1);
                float gap = positions.get(index).getXDirAdj()-previous.getXDirAdj()-previous.getWidthDirAdj();
                if (gap < COLUMN_GAP) continue;
                addText(left,positionedValue(positions.subList(start,index)));
                start = index;
                left = positions.get(index).getXDirAdj();
            }
            addText(left,start == 0 ? text : positionedValue(positions.subList(start,positions.size())));
        }

        private static String positionedValue(List<TextPosition> positions) {
            var text = new StringBuilder();
            for (int index=0; index<positions.size(); index++) {
                var position = positions.get(index);
                if (index > 0) {
                    var previous = positions.get(index-1);
                    float gap = position.getXDirAdj()-previous.getXDirAdj()-previous.getWidthDirAdj();
                    if (gap > position.getWidthOfSpace()*0.55f) text.append(' ');
                }
                text.append(position.getUnicode());
            }
            return text.toString();
        }

        private void addText(float left,String text) {
            String clean = safeLine(text);
            if (!clean.isEmpty() && Float.isFinite(left)) {
                words.add(new Word(left,clean));
                length += clean.length() + 1;
            }
        }

        @Override
        protected void writeLineSeparator() throws IOException {
            super.writeLineSeparator();
            finishRow();
        }

        private void finishRow() {
            if (!words.isEmpty() && rows.size() < MAX_LINES_PER_PAGE) {
                rows.add(new TextRow(page,List.copyOf(words)));
            }
            words.clear();
            length = 0;
        }
    }

    private static BufferedImage render(PDDocument document,int page,int maxEdge) throws IOException {
        var box = document.getPage(page-1).getCropBox();
        float longest = Math.max(box.getWidth(),box.getHeight());
        if (!Float.isFinite(longest) || longest <= 0f) throw new IOException("Invalid page dimensions");
        var renderer = new PDFRenderer(document);
        renderer.setSubsamplingAllowed(true);
        return renderer.renderImage(page-1, Math.min(3f, maxEdge/longest), ImageType.RGB);
    }

    private static BufferedImage image(byte[] bytes) throws IOException {
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (stream == null) throw new IOException("Image stream unavailable");
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Image decoder unavailable");
            var reader = readers.next();
            try {
                reader.setInput(stream,true,true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width*height > MAX_PIXELS) throw bad("Use an image under 16 megapixels.");
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage fit(BufferedImage source,int maxEdge) {
        int width = source.getWidth();
        int height = source.getHeight();
        double factor = Math.min(1d,maxEdge/(double) Math.max(width,height));
        int targetWidth = Math.max(1,(int)Math.floor(width*factor));
        int targetHeight = Math.max(1,(int)Math.floor(height*factor));
        var scaled = new BufferedImage(targetWidth,targetHeight,BufferedImage.TYPE_INT_RGB);
        Graphics2D paint = scaled.createGraphics();
        try {
            paint.setColor(java.awt.Color.WHITE);
            paint.fillRect(0,0,targetWidth,targetHeight);
            paint.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            paint.drawImage(source,0,0,targetWidth,targetHeight,null);
        } finally {
            paint.dispose();
        }
        return scaled;
    }

    private static List<Line> ocr(BufferedImage image,int page) {
        Path input = null;
        Path output = null;
        Process job = null;
        try {
            input = Files.createTempFile("tmsone-intake-",".png");
            output = Files.createTempFile("tmsone-intake-",".tsv");
            if (!ImageIO.write(fit(image,2250),"png",input.toFile())) return List.of();
            job = new ProcessBuilder("tesseract",input.toString(),"stdout","-l","eng+ara","--psm","6","tsv")
                .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            if (!job.waitFor(11,TimeUnit.SECONDS) || job.exitValue() != 0 || Files.size(output) > MAX_OCR_OUTPUT) return List.of();
            return tsv(Files.readAllLines(output,StandardCharsets.UTF_8),page);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (IOException unavailable) {
            return List.of();
        } finally {
            if (job != null && job.isAlive()) job.destroyForcibly();
            discard(input);
            discard(output);
        }
    }

    private static List<Line> tsv(List<String> rows,int page) {
        Map<String,OcrLine> lines = new LinkedHashMap<>();
        for (String row : rows) {
            String[] fields = row.split("\\t",12);
            if (fields.length != 12 || !"5".equals(fields[0]) || fields[11].isBlank()) continue;
            try {
                double confidence = Double.parseDouble(fields[10]);
                if (!Double.isFinite(confidence) || confidence < 0 || confidence > 100) continue;
                String key = String.join(":",fields[2],fields[3],fields[4]);
                lines.computeIfAbsent(key,ignored -> new OcrLine()).append(fields[11],confidence);
            } catch (NumberFormatException ignored) { }
        }
        return lines.values().stream().limit(MAX_LINES_PER_PAGE).map(line ->
            new Line(page,safeLine(line.content.toString()),"OCR",(int)Math.round(line.confidence/line.words)))
            .filter(line -> !line.text().isBlank()).toList();
    }

    private static String safeLine(String text) {
        String normalized = Normalizer.normalize(text,Normalizer.Form.NFKC)
            .replaceAll("[\\p{Cc}\\p{Cf}]"," ").replaceAll("\\s+"," ").strip();
        return normalized.length() <= MAX_LINE_CHARS ? normalized : normalized.substring(0,MAX_LINE_CHARS);
    }

    private static void discard(Path path) {
        if (path != null) {
            try { Files.deleteIfExists(path); } catch (IOException ignored) { }
        }
    }

    private static ResponseStatusException bad(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,detail);
    }

    private static ResponseStatusException busy() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Document processing is busy. Try again shortly.");
    }

    private static final class OcrLine {
        private final StringBuilder content = new StringBuilder();
        private double confidence;
        private int words;

        void append(String word,double score) {
            if (words > 0) content.append(' ');
            content.append(word);
            confidence += score;
            words++;
        }
    }
}

package com.tmsone.platform.documents;

import com.openhtmltopdf.bidi.support.ICUBidiReorderer;
import com.openhtmltopdf.bidi.support.ICUBidiSplitter;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.TextDirection;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Bidi;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

public final class TmsOnePdf {
    static final String PRINT_ORGANIZATION = "printOrganization";
    static final String PRINT_BRANCH = "printBranch";
    private static final String FONT_FAMILY = "tmsOne.ai Sans";
    private static final int PREVIEW_ROW_LIMIT = 12;
    private static final int PREVIEW_NOTE_LENGTH = 2500;
    private static final DateTimeFormatter LOCAL_DATE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private static final DateTimeFormatter OFFSET_DATE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss xxx");

    private TmsOnePdf() { }

    public static Document document(boolean arabic, boolean landscape, String englishTitle, String arabicTitle, Object reference) {
        return new Document(arabic, landscape, arabic ? arabicTitle : englishTitle, reference, "");
    }

    public static Document report(boolean arabic, String englishTitle, String arabicTitle, Object reference) {
        return new Document(arabic, true, arabic ? arabicTitle : englishTitle, reference, """
            body { font-size: 8.5pt; line-height: 1.3; }
            .hero { margin-bottom: 8pt; padding-bottom: 6pt; }
            h1 { font-size: 19pt; }
            h2 { font-size: 11pt; margin: 10pt 0 3pt; }
            h2 + p { page-break-after: avoid; }
            p { margin: 2pt 0 3pt; }
            th, td { padding: 4pt 6pt; }
            .facts td { padding: 3pt 6pt; }
            """);
    }

    public static Field field(String key, String english, String arabic) {
        return new Field(key, english, arabic);
    }

    public static BodyField bodyField(String key, String english, String arabic) {
        return bodyField(key, english, arabic, false, true);
    }

    public static BodyField bodyField(String key, String english, String arabic, boolean required, boolean defaultVisible) {
        return new BodyField(key, english, arabic, required, required || defaultVisible);
    }

    @SuppressWarnings("unchecked")
    public static Map<String,Object> record(Map<String,Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? Map.of() : (Map<String,Object>) value;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String,Object>> records(Map<String,Object> payload, String key) {
        return (List<Map<String,Object>>) payload.getOrDefault(key, List.of());
    }

    public record Field(String key, String english, String arabic) {
        String label(boolean rtl) {
            return rtl ? arabic : english;
        }
    }

    public record BodyField(String key, String en, String ar, boolean required, boolean defaultVisible) {
        private Field field() { return new Field(key, en, ar); }

        private Field field(DocumentLayout.BodyField override) {
            return new Field(key, override.textEn() == null ? en : override.textEn(),
                override.textAr() == null ? ar : override.textAr());
        }
    }

    public record BodySection(String key, String en, String ar, String kind, List<BodyField> fields) {
        private List<Field> defaultFields() {
            return fields.stream().filter(BodyField::defaultVisible).map(BodyField::field).toList();
        }

        private List<Field> configuredFields(DocumentLayout.BodySection section) {
            var available = new LinkedHashMap<String,BodyField>();
            fields.forEach(field -> available.put(field.key(), field));
            var configured = new ArrayList<Field>();
            for (var selected : section.fields()) {
                var field = available.remove(selected.key());
                if (field != null) configured.add(field.required() ? field.field() : field.field(selected));
            }
            available.values().stream().filter(BodyField::required).map(BodyField::field).forEach(configured::add);
            return configured;
        }
    }

    private record BodyPart(BodySection section, int start, int end, Map<String,Object> details,
                            List<Map<String,Object>> records) { }

    record PreviewData(String title, String reference, Map<String,Object> values, List<PreviewSection> bodySections,
                       List<PreviewSupplement> supplements) { }

    record PreviewSection(String key, Map<String,String> details, List<Map<String,String>> records, Integer totalRows) { }

    record PreviewSupplement(String afterSection, String heading, String text, List<PreviewFact> facts) { }

    record PreviewFact(String label, String value) { }

    public static final class Document {
        private final boolean rtl;
        private final String title;
        private final String reference;
        private final StringBuilder html;
        private final int endOfStyles;
        private final int startOfContent;
        private final Map<String,Field> layoutFields = new LinkedHashMap<>();
        private final Map<String,Object> layoutValues = new LinkedHashMap<>();
        private final Map<String,BodyPart> body = new LinkedHashMap<>();
        private final List<PreviewSupplement> supplements = new ArrayList<>();
        private String lastSection;
        private DocumentLayout layout;

        private Document(boolean rtl, boolean landscape, String title, Object reference, String extraStyles) {
            this.rtl = rtl;
            this.title = title;
            this.reference = displayText(reference);
            String direction = rtl ? "rtl" : "ltr";
            String alignment = rtl ? "right" : "left";
            String pageCounter = rtl ? "counter(page)" : "counter(page) \" / \" counter(pages)";
            html = new StringBuilder("""
                <html xmlns="http://www.w3.org/1999/xhtml" lang="%s" dir="%s">
                <head><meta charset="UTF-8" /><title>%s</title><style>
                @page { size: A4 %s; margin: 14mm 13mm 17mm;
                    @bottom-left { content: "tmsOne.ai"; font-family: "tmsOne.ai Sans"; font-size: 8pt; color: #526580; }
                    @bottom-right { content: %s;
                        font-family: "tmsOne.ai Sans"; font-size: 8pt; color: #526580; }
                }
                html { direction: %s; }
                body { font-family: "tmsOne.ai Sans"; font-size: 9pt; line-height: 1.45; color: #182c46; text-align: %s; }
                .hero { border-bottom: 2pt solid #2081bc; margin-bottom: 12pt; padding-bottom: 10pt; }
                .wordmark { color: #1d679a; font-weight: bold; font-size: 9pt; }
                h1 { font-size: 21pt; margin: 4pt 0 2pt; }
                h2 { font-size: 12pt; margin: 14pt 0 5pt; page-break-after: avoid; }
                p { margin: 4pt 0; white-space: pre-wrap; word-wrap: break-word; }
                .subtle { color: #526580; }
                .value-ltr { direction: ltr; }
                table { width: 100%%; table-layout: fixed; border-collapse: separate; border-spacing: 0; -fs-table-paginate: paginate; }
                th, td { border-bottom: 0.55pt solid #d9e5ef; padding: 5pt 6pt; text-align: %s;
                    vertical-align: top; word-wrap: break-word; }
                th { background-color: #ebf3fa; font-weight: bold; }
                tr { page-break-inside: avoid; }
                .facts { page-break-inside: avoid; }
                .facts td { width: 50%%; padding: 4pt 6pt; }
                .facts strong { display: block; color: #345877; font-size: 8pt; }
                .facts p { margin: 1pt 0 0; }
                .column-group { page-break-before: always; }
                %s</style></head><body><div class="hero"><div class="wordmark" dir="ltr">tmsOne.ai</div><h1>%s</h1>
                <p class="subtle%s">%s</p></div>
                """.formatted(rtl ? "ar" : "en", direction, escape(title), landscape ? "landscape" : "portrait",
                    pageCounter, direction, alignment, alignment,
                    extraStyles, escape(title), rtl && isLeftToRight(reference) ? " value-ltr" : "", escape(reference)));
            endOfStyles = html.indexOf("</style>");
            startOfContent = html.indexOf("<body>") + "<body>".length();
            remember(field("reference", "Reference", "المرجع"), reference);
            remember(field(PRINT_ORGANIZATION, "Organisation name", "اسم المؤسسة"), null);
            remember(field(PRINT_BRANCH, "Operating branch", "الفرع التشغيلي"), null);
        }

        public Document facts(Map<String,Object> values, Field... fields) {
            for (Field field : fields) remember(field, values.get(field.key()));
            appendFacts(html, values, List.of(fields));
            if (fields.length > 0) {
                var facts = new ArrayList<PreviewFact>(fields.length);
                for (Field field : fields) facts.add(new PreviewFact(field.label(rtl), displayText(values.get(field.key()))));
                supplements.add(new PreviewSupplement(lastSection, null, null, List.copyOf(facts)));
            }
            return this;
        }

        public Document bodyDetails(String key, String english, String arabic, Map<String,Object> details,
                BodyField... fields) {
            var section = new BodySection(key, english, arabic, "DETAILS", List.of(fields));
            int start = html.length();
            for (BodyField field : fields) remember(field.field(), details.get(field.key()));
            appendFacts(html, details, section.defaultFields());
            addBody(section, start, details, null);
            return this;
        }

        public Document bodyRecords(String key, String english, String arabic, List<Map<String,Object>> records,
                BodyField... fields) {
            var section = new BodySection(key, english, arabic, "TABLE", List.of(fields));
            int start = html.length();
            appendRecords(html, english, arabic, records, section.defaultFields());
            addBody(section, start, null, records);
            return this;
        }

        private void addBody(BodySection section, int start, Map<String,Object> details, List<Map<String,Object>> records) {
            if (body.putIfAbsent(section.key(), new BodyPart(section, start, html.length(), details, records)) != null) {
                throw new IllegalStateException("Duplicate print section " + section.key());
            }
            lastSection = section.key();
        }

        public List<BodySection> bodySections() {
            return body.values().stream().map(BodyPart::section).toList();
        }

        private void appendFacts(StringBuilder output, Map<String,Object> values, List<Field> fields) {
            if (fields.isEmpty()) return;
            output.append("<table class=\"facts\"><tbody>");
            for (int i = 0; i < fields.size(); i += 2) {
                output.append("<tr>");
                factCell(output, fields.get(i), values);
                if (i + 1 < fields.size()) {
                    factCell(output, fields.get(i + 1), values);
                } else {
                    output.append("<td></td>");
                }
                output.append("</tr>");
            }
            output.append("</tbody></table>");
        }

        private void appendPositionedFacts(StringBuilder output, Map<String,Object> values, List<Field> fields,
                DocumentLayout.BodySection selection) {
            var positions = new LinkedHashMap<String,DocumentLayout.BodyField>();
            selection.fields().forEach(field -> positions.put(field.key(), field));
            if (fields.isEmpty()) return;
            if (fields.stream().anyMatch(field -> !positions.containsKey(field.key())
                    || positions.get(field.key()).row() == null || positions.get(field.key()).column() == null)) {
                appendFacts(output, values, fields);
                return;
            }
            var slots = new LinkedHashMap<Integer,Field>();
            for (Field field : fields) {
                var position = positions.get(field.key());
                slots.put((position.row() - 1) * 2 + position.column(), field);
            }
            int last = Collections.max(slots.keySet());
            output.append("<table class=\"facts facts-positioned\" style=\"page-break-inside:auto\"><tbody>");
            for (int start = 1; start <= last; start += 2) {
                output.append("<tr>");
                for (int slot = start; slot <= start + 1; slot++) {
                    var field = slots.get(slot);
                    if (field == null) {
                        output.append("<td>&#160;</td>");
                    } else {
                        factCell(output, field, values);
                    }
                }
                output.append("</tr>");
            }
            output.append("</tbody></table>");
        }

        private void factCell(StringBuilder output, Field field, Map<String,Object> values) {
            Object value = values.get(field.key());
            output.append("<td><strong>").append(escape(field.label(rtl))).append("</strong><p").append(direction(value)).append(">")
                .append(escape(value)).append("</p></td>");
        }

        public Document note(String key, String english, String arabic, Object value) {
            remember(field(key, english, arabic), value);
            return note(english, arabic, value);
        }

        public Document note(String english, String arabic, Object value) {
            if (value != null && !value.toString().isBlank()) {
                String heading = rtl ? arabic : english;
                html.append("<h2>").append(escape(heading)).append("</h2><p>").append(escape(value)).append("</p>");
                String text = displayText(value);
                if (text.length() > PREVIEW_NOTE_LENGTH) {
                    int end = Character.isHighSurrogate(text.charAt(PREVIEW_NOTE_LENGTH - 1))
                        ? PREVIEW_NOTE_LENGTH - 1 : PREVIEW_NOTE_LENGTH;
                    text = text.substring(0, end) + "…";
                }
                supplements.add(new PreviewSupplement(lastSection, heading, text, null));
            }
            return this;
        }

        public Document records(String english, String arabic, List<Map<String,Object>> records, Field... fields) {
            appendRecords(html, english, arabic, records, List.of(fields));
            return this;
        }

        private void appendRecords(StringBuilder output, String english, String arabic,
                List<Map<String,Object>> records, List<Field> fields) {
            if (fields.isEmpty()) return;
            output.append("<h2>").append(escape(rtl ? arabic : english)).append("</h2>");
            List<String> headers = new ArrayList<>(fields.size());
            for (Field field : fields) headers.add(field.label(rtl));
            List<List<?>> rows = new ArrayList<>(records.size());
            for (Map<String,Object> record : records) {
                List<Object> cells = new ArrayList<>(fields.size());
                for (Field field : fields) cells.add(record.get(field.key()));
                rows.add(cells);
            }
            appendSectionTable(output, headers, rows);
        }

        public Document table(List<String> headers, List<? extends List<?>> rows) {
            appendSectionTable(html, headers, rows);
            return this;
        }

        private void appendSectionTable(StringBuilder output, List<String> headers, List<? extends List<?>> rows) {
            if (rows.isEmpty()) {
                output.append("<p class=\"subtle\">").append(rtl ? "لا توجد سجلات." : "No records.").append("</p>");
                return;
            }
            if (headers.size() <= 9) {
                appendTable(output, headers, rows, 0, headers.size(), false);
                return;
            }
            for (int start = 0; start < headers.size(); start += 8) {
                int end = Math.min(start + 8, headers.size());
                output.append(start == 0 ? "<div>" : "<div class=\"column-group\">");
                output.append("<h2>").append(rtl ? "الأعمدة من " : "Columns ").append(start + 1)
                    .append(rtl ? " إلى " : " - ").append(end).append("</h2>");
                appendTable(output, headers, rows, start, end, true);
                output.append("</div>");
            }
        }

        private void appendTable(StringBuilder output, List<String> headers, List<? extends List<?>> rows,
                int start, int end, boolean numbered) {
            output.append("<table><thead><tr>");
            if (numbered) output.append("<th style=\"width: 7%\">#</th>");
            for (int i = start; i < end; i++) output.append("<th>").append(escape(headers.get(i))).append("</th>");
            output.append("</tr></thead><tbody>");
            int rowNumber = 0;
            for (List<?> row : rows) {
                output.append("<tr>");
                if (numbered) output.append("<td>").append(++rowNumber).append("</td>");
                for (int i = start; i < end; i++) {
                    Object value = i < row.size() ? row.get(i) : null;
                    output.append("<td").append(direction(value)).append(">").append(escape(value)).append("</td>");
                }
                output.append("</tr>");
            }
            output.append("</tbody></table>");
        }

        private String direction(Object value) {
            return rtl && isLeftToRight(value) ? " class=\"value-ltr\"" : "";
        }

        public List<Field> fields() {
            return List.copyOf(layoutFields.values());
        }

        boolean arabic() {
            return rtl;
        }

        public Map<String,Object> values() {
            return Collections.unmodifiableMap(new LinkedHashMap<>(layoutValues));
        }

        PreviewData previewData(List<DocumentSource.Field> fields, Map<String,Object> values) {
            var available = new LinkedHashMap<>(layoutValues);
            available.putAll(values);
            var mapped = new LinkedHashMap<String,Object>();
            for (var field : fields) mapped.put(field.key(), previewValue(available.get(field.key())));
            mapped.put("timezone", previewValue(available.get("timezone")));
            mapped.put("currency", previewValue(available.get("currency")));

            var sections = new ArrayList<PreviewSection>();
            for (var part : body.values()) {
                var section = part.section();
                if (part.details() != null) {
                    sections.add(new PreviewSection(section.key(), displayFields(section, part.details()), null, null));
                } else {
                    var records = part.records().stream().limit(PREVIEW_ROW_LIMIT).map(row -> displayFields(section, row)).toList();
                    sections.add(new PreviewSection(section.key(), null, records, part.records().size()));
                }
            }
            return new PreviewData(title, reference, mapped, sections, List.copyOf(supplements));
        }

        private static Object previewValue(Object value) {
            return value == null || value instanceof Number || value instanceof Boolean ? value : displayText(value);
        }

        private static Map<String,String> displayFields(BodySection section, Map<String,Object> values) {
            var display = new LinkedHashMap<String,String>();
            for (var field : section.fields()) display.put(field.key(), displayText(values.get(field.key())));
            return display;
        }

        private void remember(Field field, Object value) {
            layoutFields.putIfAbsent(field.key(), field);
            layoutValues.putIfAbsent(field.key(), value);
        }

        public Document withLayout(DocumentLayout layout, Map<String,Object> values) {
            this.layout = layout;
            layoutValues.putAll(values);
            return this;
        }

        public ResponseEntity<byte[]> download(String filename) {
            return respond(filename, ContentDisposition.attachment());
        }

        public ResponseEntity<byte[]> preview(String filename) {
            return respond(filename, ContentDisposition.inline());
        }

        private ResponseEntity<byte[]> respond(String filename, ContentDisposition.Builder disposition) {
            String safeFilename = filename.replaceAll("[^a-zA-Z0-9._-]", "-");
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.filename(safeFilename).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(render());
        }

        private byte[] render() {
            var output = new ByteArrayOutputStream();
            var renderer = new PdfRendererBuilder();
            Set<String> embeddedImages = layout == null ? Set.of() : layout.imageUris();
            renderer.useUriResolver((baseUri, uri) -> uri != null && embeddedImages.contains(uri) ? uri : null);
            Path fontDirectory = Path.of(System.getenv().getOrDefault("TMSONE_PDF_FONT_DIRECTORY",
                "/usr/share/fonts/truetype/dejavu"));
            renderer.useFont(fontDirectory.resolve("DejaVuSans.ttf").toFile(), FONT_FAMILY, 400, FontStyle.NORMAL, true);
            renderer.useFont(fontDirectory.resolve("DejaVuSans-Bold.ttf").toFile(), FONT_FAMILY, 700, FontStyle.NORMAL, true);
            Path italic = fontDirectory.resolve("DejaVuSans-Oblique.ttf");
            if (layout != null && Files.isReadable(italic)) renderer.useFont(italic.toFile(), FONT_FAMILY, 400, FontStyle.ITALIC, true);
            if (layout != null && layout.blocks().stream().anyMatch(block -> "SERIF".equals(block.fontFamily()))) {
                registerFamily(renderer, fontDirectory, "tmsOne.ai Serif", "DejaVuSerif", "Italic");
            }
            if (layout != null && layout.blocks().stream().anyMatch(block -> "MONO".equals(block.fontFamily()))) {
                registerFamily(renderer, fontDirectory, "tmsOne.ai Mono", "DejaVuSansMono", "Oblique");
            }
            renderer.useUnicodeBidiSplitter(new ICUBidiSplitter.ICUBidiSplitterFactory());
            renderer.useUnicodeBidiReorderer(new ICUBidiReorderer());
            renderer.defaultTextDirection(rtl ? TextDirection.RTL : TextDirection.LTR);
            renderer.withHtmlContent(html(), null);
            renderer.toStream(output);
            try {
                renderer.run();
            } catch (Exception error) {
                throw new IllegalStateException("Could not render tmsOne.ai PDF", error);
            }
            return output.toByteArray();
        }

        private static void registerFamily(PdfRendererBuilder renderer, Path directory, String family, String stem,
                String italicSuffix) {
            registerFont(renderer, directory.resolve(stem + ".ttf"), family, 400, FontStyle.NORMAL);
            registerFont(renderer, directory.resolve(stem + "-Bold.ttf"), family, 700, FontStyle.NORMAL);
            registerFont(renderer, directory.resolve(stem + "-" + italicSuffix + ".ttf"), family, 400, FontStyle.ITALIC);
        }

        private static void registerFont(PdfRendererBuilder renderer, Path file, String family, int weight, FontStyle style) {
            if (Files.isReadable(file)) renderer.useFont(file.toFile(), family, weight, style, true);
        }

        public String html() {
            if (layout == null) return html + "</body></html>";
            return html.substring(0, endOfStyles) + DocumentLayoutRenderer.styles(layout)
                + html.substring(endOfStyles, startOfContent)
                + DocumentLayoutRenderer.content(layout, rtl, layoutValues, layoutFields, renderBody(), this::relatedTable)
                + "</body></html>";
        }

        private String renderBody() {
            if (layout.bodySections() == null || layout.bodySections().isEmpty()) return html.substring(startOfContent);
            var configured = new LinkedHashMap<String,DocumentLayout.BodySection>();
            layout.bodySections().forEach(section -> configured.put(section.key(), section));
            var output = new StringBuilder();
            int position = startOfContent;
            for (var part : body.values()) {
                var section = part.section();
                var selection = configured.get(section.key());
                if (selection == null) continue;
                output.append(html, position, part.start());
                List<Field> fields = section.configuredFields(selection);
                if (part.details() != null) {
                    if (selection.fields().stream().anyMatch(field -> field.row() != null)) {
                        appendPositionedFacts(output, part.details(), fields, selection);
                    } else {
                        appendFacts(output, part.details(), fields);
                    }
                } else {
                    appendRecords(output, section.en(), section.ar(), part.records(), fields);
                }
                position = part.end();
            }
            return output.append(html, position, html.length()).toString();
        }

        private String relatedTable(DocumentLayout.Block block) {
            var part = body.get(block.tableSection());
            if (part == null || part.records() == null) return "";
            var section = part.section();
            List<Field> fields = section.defaultFields();
            if (block.tableFields() != null) {
                var available = new LinkedHashMap<String,BodyField>();
                section.fields().forEach(field -> available.put(field.key(),field));
                fields = block.tableFields().stream().map(available::get).filter(java.util.Objects::nonNull)
                    .map(BodyField::field).toList();
                if (fields.isEmpty()) return "";
            }
            var output = new StringBuilder();
            appendRecords(output, block.textEn() == null ? section.en() : block.textEn(),
                block.textAr() == null ? section.ar() : block.textAr(), part.records(), fields);
            return output.toString();
        }
    }

    static boolean isLeftToRight(Object value) {
        if (value == null) return false;
        char[] chars = value.toString().toCharArray();
        return !Bidi.requiresBidi(chars, 0, chars.length);
    }

    private static String displayText(Object value) {
        String text = switch (value) {
            case null -> "-";
            case BigDecimal number -> number.stripTrailingZeros().toPlainString();
            case LocalDateTime date -> date.format(LOCAL_DATE_TIME);
            case OffsetDateTime date -> date.format(OFFSET_DATE_TIME);
            default -> value.toString();
        };
        return text.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", "");
    }

    static String escape(Object value) {
        return displayText(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;");
    }
}

package com.tmsone.platform.shared;

import com.tmsone.platform.analytics.AnalyticsWorkbook;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

public final class ExcelImport {
    private static final long MAX_UPLOAD = 4 * 1024 * 1024;
    private static final int MAX_EXPANDED = 24 * 1024 * 1024;
    private static final int MAX_ROWS = 5_000;
    private static final int MAX_COLUMNS = 160;
    private static final int MAX_CELLS = 150_000;
    private static final MediaType XLSX =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final Pattern CELL = Pattern.compile("([A-Z]{1,3})([1-9][0-9]{0,6})");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final Set<String> REFERENCE_SHEETS = Set.of("Instructions","Example","Example Materials","Example Containers");

    private ExcelImport() { }

    public record Report(String fileIssue, List<Row> rows, List<Created> created) {
        public static Report rejected(String code) { return new Report(code,List.of(),List.of()); }
        public boolean ready() {
            return fileIssue == null && !rows.isEmpty() && rows.stream().noneMatch(row ->
                row.issues().stream().anyMatch(issue -> "ERROR".equals(issue.severity())));
        }
    }
    public record Row(String sheet, int row, String reference, String summary, List<Issue> issues) { }
    public record Issue(String cell, String field, String code, String message, String severity) { }
    public record Created(UUID id, String reference) { }
    public record TemplateSheet(String name, List<String> headers, Map<String,String> example) { }

    public static final class Problem extends RuntimeException {
        private final String code;
        public Problem(String code) { super(code); this.code = code; }
        public String code() { return code; }
    }

    public record InputRow(String sheet, int row, Map<String,String> values, Map<String,String> cells) {
        public String value(String field) { return values.get(field); }
        public String cell(String field) { return cells.get(field); }
        public Issue issue(String field, String code, String message) {
            return new Issue(field == null ? null : cell(field),field,code,message,"ERROR");
        }
    }

    public static final class Book {
        private final Map<String,List<SheetRow>> sheets;
        private Book(Map<String,List<SheetRow>> sheets) { this.sheets = sheets; }
        public boolean has(String sheet) { return sheets.containsKey(sheet); }
        public void requireSheets(Set<String> allowed) {
            if (sheets.keySet().stream().anyMatch(name -> !allowed.contains(name) && !REFERENCE_SHEETS.contains(name))) {
                throw new Problem("UNEXPECTED_SHEET");
            }
        }

        public List<InputRow> rows(String sheet, Set<String> required, Set<String> optional) {
            var source = sheets.get(sheet);
            if (source == null) throw new Problem("MISSING_SHEET");
            if (source.isEmpty()) throw new Problem("INVALID_HEADER");
            SheetRow heading = source.getFirst();
            Map<Integer,String> headers = new LinkedHashMap<>();
            Set<String> names = new HashSet<>();
            for (var entry : heading.values().entrySet()) {
                String field = entry.getValue().toLowerCase(Locale.ROOT);
                if ((!required.contains(field) && !optional.contains(field)) || !names.add(field)) {
                    throw new Problem("INVALID_HEADER");
                }
                headers.put(entry.getKey(),field);
            }
            if (!names.containsAll(required)) throw new Problem("INVALID_HEADER");

            List<InputRow> result = new ArrayList<>();
            for (SheetRow record : source.subList(1,source.size())) {
                if (record.values().keySet().stream().anyMatch(column -> !headers.containsKey(column))) {
                    throw new Problem("VALUE_WITHOUT_HEADER");
                }
                Map<String,String> values = new LinkedHashMap<>();
                Map<String,String> cells = new LinkedHashMap<>();
                headers.forEach((column,field) -> {
                    String value = record.values().get(column);
                    if (value != null) values.put(field,value);
                    cells.put(field,columnName(column)+record.number());
                });
                result.add(new InputRow(sheet,record.number(),Map.copyOf(values),Map.copyOf(cells)));
            }
            return List.copyOf(result);
        }
    }

    public static ResponseEntity<byte[]> template(String filename, boolean rtl, List<TemplateSheet> sheets,
                                                   List<String> instructions) {
        List<AnalyticsWorkbook.Sheet> workbook = new ArrayList<>();
        List<AnalyticsWorkbook.Sheet> examples = new ArrayList<>();
        for (TemplateSheet sheet : sheets) {
            var headings = sheet.headers().stream()
                .map(key -> new AnalyticsWorkbook.Heading(key,key,Math.clamp(key.length()+5,18,40))).toList();
            workbook.add(new AnalyticsWorkbook.Sheet(sheet.name(),sheet.name(),headings,List.of(),false,List.of()));
            String exampleName = examples.isEmpty() ? "Example" : "Example " + sheet.name();
            String exampleNote = rtl
                ? "مثال توضيحي فقط. أدخل سجلاتك في ورقة «" + sheet.name() + "»."
                : "Example only. Enter your records on the " + sheet.name() + " worksheet.";
            var row = sheet.headers().stream().map(sheet.example()::get).toList();
            examples.add(new AnalyticsWorkbook.Sheet(exampleName,exampleName,headings,List.of(row),false,List.of(exampleNote)));
        }
        workbook.addAll(examples);
        List<List<String>> help = new ArrayList<>();
        help.add(List.of(rtl
            ? "راجع أوراق Example للاطلاع على نماذج معبأة. يتم تجاهل هذه الأوراق عند الاستيراد."
            : "See the Example sheets for completed samples. These sheets are skipped during import."));
        instructions.forEach(instruction -> help.add(List.of(instruction)));
        workbook.add(new AnalyticsWorkbook.Sheet("Instructions","Instructions",
            List.of(new AnalyticsWorkbook.Heading("How to fill this workbook","كيفية تعبئة هذا المصنف",100)),help,false,List.of()));
        var output = new ByteArrayOutputStream();
        AnalyticsWorkbook.writeTemplate(output,workbook,rtl);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(XLSX)
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename).build().toString())
            .header("X-Content-Type-Options","nosniff").body(output.toByteArray());
    }

    public static Book read(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_UPLOAD) throw new Problem("FILE_SIZE");
        if (file.getOriginalFilename() == null || !file.getOriginalFilename().toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new Problem("INVALID_FILE_TYPE");
        }
        try {
            var parts = zipParts(file);
            Document manifest = xml(parts.get("xl/workbook.xml"));
            Document relationships = xml(parts.get("xl/_rels/workbook.xml.rels"));
            Map<String,String> sheetPaths = new HashMap<>();
            for (Element relation : descendants(relationships,"Relationship")) {
                if (!relation.getAttribute("Type").endsWith("/worksheet")) continue;
                if ("External".equals(relation.getAttribute("TargetMode"))) throw new Problem("INVALID_WORKBOOK");
                String target = relation.getAttribute("Target");
                String path = target.startsWith("/") ? target.substring(1) : "xl/"+target;
                if (!path.matches("xl/worksheets/[A-Za-z0-9_.-]+\\.xml")) throw new Problem("INVALID_WORKBOOK");
                sheetPaths.put(relation.getAttribute("Id"),path);
            }
            var shared = new ArrayList<String>();
            if (parts.containsKey("xl/sharedStrings.xml")) {
                for (Element item : descendants(xml(parts.get("xl/sharedStrings.xml")),"si")) shared.add(richText(item));
            }
            List<Style> styles = styles(parts.get("xl/styles.xml"));
            boolean date1904 = descendants(manifest,"workbookPr").stream()
                .anyMatch(item -> Set.of("1","true").contains(item.getAttribute("date1904")));
            Map<String,List<SheetRow>> sheets = new LinkedHashMap<>();
            Bound bound = new Bound();
            for (Element sheet : descendants(manifest,"sheet")) {
                String name = sheet.getAttribute("name");
                String relationship = sheet.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships","id");
                if (relationship.isEmpty()) relationship = sheet.getAttribute("r:id");
                if (name.isBlank() || !sheetPaths.containsKey(relationship) || sheets.containsKey(name) || sheets.size() >= 20) {
                    throw new Problem("INVALID_WORKBOOK");
                }
                sheets.put(name, REFERENCE_SHEETS.contains(name) ? List.of()
                    : parseSheet(xml(parts.get(sheetPaths.get(relationship))),shared,styles,date1904,bound));
            }
            if (sheets.isEmpty()) throw new Problem("INVALID_WORKBOOK");
            return new Book(Map.copyOf(sheets));
        } catch (IOException | SAXException | ParserConfigurationException | ArithmeticException | NumberFormatException error) {
            throw new Problem("INVALID_WORKBOOK");
        }
    }

    private static Map<String,byte[]> zipParts(MultipartFile file) throws IOException {
        Map<String,byte[]> parts = new HashMap<>();
        Set<String> names = new HashSet<>();
        try (var zip = new ZipInputStream(file.getInputStream())) {
            byte[] buffer = new byte[8192];
            int expanded = 0;
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (!names.add(name) || names.size() > 256) throw new Problem("WORKBOOK_LIMIT");
                if (name.endsWith("vbaProject.bin")) throw new Problem("INVALID_WORKBOOK");
                var output = new ByteArrayOutputStream();
                boolean keep = Set.of("xl/workbook.xml","xl/_rels/workbook.xml.rels","xl/sharedStrings.xml","xl/styles.xml").contains(name)
                    || name.startsWith("xl/worksheets/") && name.endsWith(".xml");
                for (int count = zip.read(buffer); count != -1; count = zip.read(buffer)) {
                    expanded += count;
                    if (expanded > MAX_EXPANDED) throw new Problem("WORKBOOK_LIMIT");
                    if (keep) output.write(buffer,0,count);
                }
                if (keep) parts.put(name,output.toByteArray());
                zip.closeEntry();
            }
        }
        return parts;
    }

    private static Document xml(byte[] data) throws ParserConfigurationException, SAXException, IOException {
        if (data == null) throw new Problem("INVALID_WORKBOOK");
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        return builder.parse(new ByteArrayInputStream(data));
    }

    private static List<SheetRow> parseSheet(Document sheet, List<String> shared, List<Style> styles, boolean date1904, Bound bound) {
        var result = new ArrayList<SheetRow>();
        int previous = 0;
        for (Element row : descendants(sheet,"row")) {
            int number = row.hasAttribute("r") ? Integer.parseInt(row.getAttribute("r")) : previous+1;
            if (number <= previous || number > 1_048_576) throw new Problem("INVALID_WORKBOOK");
            previous = number;
            Map<Integer,String> values = new LinkedHashMap<>();
            int next = 0;
            for (Element cell : children(row,"c")) {
                if (++bound.cells > MAX_CELLS) throw new Problem("WORKBOOK_LIMIT");
                int column = next;
                if (cell.hasAttribute("r")) {
                    var reference = CELL.matcher(cell.getAttribute("r"));
                    if (!reference.matches() || Integer.parseInt(reference.group(2)) != number) throw new Problem("INVALID_WORKBOOK");
                    column = columnIndex(reference.group(1));
                }
                if (column < next) throw new Problem("INVALID_WORKBOOK");
                next = column+1;
                if (!children(cell,"f").isEmpty()) throw new Problem("FORMULA_NOT_ALLOWED");
                String value = cellValue(cell,shared,styles,date1904);
                if (value == null || value.isBlank()) continue;
                if (column >= MAX_COLUMNS || value.length() > 32_767) throw new Problem("WORKBOOK_LIMIT");
                values.put(column,value.strip());
            }
            if (!values.isEmpty()) {
                if (++bound.rows > MAX_ROWS) throw new Problem("ROW_LIMIT");
                result.add(new SheetRow(number,values));
            }
        }
        return result;
    }

    private static String cellValue(Element cell, List<String> shared, List<Style> styles, boolean date1904) {
        String type = cell.getAttribute("t");
        if ("inlineStr".equals(type)) return richText(cell);
        var values = children(cell,"v");
        if (values.isEmpty()) return null;
        String value = values.getFirst().getTextContent().strip();
        if (value.isEmpty()) return null;
        return switch (type) {
            case "s" -> {
                int index = Integer.parseInt(value);
                if (index < 0 || index >= shared.size()) throw new Problem("INVALID_WORKBOOK");
                yield shared.get(index);
            }
            case "str" -> value;
            case "b" -> switch (value) {
                case "0" -> "false";
                case "1" -> "true";
                default -> throw new Problem("INVALID_WORKBOOK");
            };
            case "d" -> value.endsWith("Z") ? value.substring(0,value.length()-1) : value;
            case "e" -> throw new Problem("CELL_ERROR");
            case "", "n" -> {
                int index = cell.hasAttribute("s") ? Integer.parseInt(cell.getAttribute("s")) : 0;
                if (index < 0 || (!styles.isEmpty() && index >= styles.size())) throw new Problem("INVALID_WORKBOOK");
                yield number(value,styles.isEmpty() ? Style.NUMBER : styles.get(index),date1904);
            }
            default -> throw new Problem("INVALID_WORKBOOK");
        };
    }

    private static String number(String value, Style style, boolean date1904) {
        BigDecimal decimal = new BigDecimal(value);
        if (decimal.precision() > 150 || Math.abs((long)decimal.scale()) > 150) throw new Problem("INVALID_WORKBOOK");
        if (style == Style.NUMBER) return decimal.stripTrailingZeros().toPlainString();
        if (decimal.signum() < 0 || decimal.compareTo(BigDecimal.valueOf(2_958_465)) > 0) throw new Problem("INVALID_WORKBOOK");
        long days = decimal.longValue();
        long seconds = decimal.subtract(BigDecimal.valueOf(days)).multiply(BigDecimal.valueOf(86_400))
            .setScale(0,RoundingMode.HALF_UP).longValueExact();
        LocalTime time = LocalTime.ofSecondOfDay(seconds % 86_400);
        if (style == Style.TIME) return TIME.format(time);
        var origin = date1904 ? LocalDate.of(1904,1,1) : LocalDate.of(1899,12,31);
        // Excel reserves day 60 for the nonexistent 29 February 1900.
        if (!date1904 && days == 60) throw new Problem("INVALID_WORKBOOK");
        LocalDate date = origin.plusDays(days + seconds/86_400 - (!date1904 && days > 60 ? 1 : 0));
        return style == Style.DATE ? date.toString() : DATE_TIME.format(LocalDateTime.of(date,time));
    }

    private static List<Style> styles(byte[] resource) throws ParserConfigurationException, SAXException, IOException {
        if (resource == null) return List.of();
        Document sheetStyles = xml(resource);
        Map<Integer,String> custom = new HashMap<>();
        for (Element item : descendants(sheetStyles,"numFmt")) {
            custom.put(Integer.parseInt(item.getAttribute("numFmtId")),item.getAttribute("formatCode"));
        }
        var formats = descendants(sheetStyles,"cellXfs");
        if (formats.isEmpty()) return List.of();
        return children(formats.getFirst(),"xf").stream().map(item -> {
            int id = Integer.parseInt(item.getAttribute("numFmtId"));
            return style(id,custom.get(id));
        }).toList();
    }

    private static Style style(int id, String format) {
        if (id == 22) return Style.DATE_TIME;
        if ((id >= 14 && id <= 17) || (id >= 27 && id <= 36) || (id >= 50 && id <= 58)) return Style.DATE;
        if ((id >= 18 && id <= 21) || (id >= 45 && id <= 47)) return Style.TIME;
        if (format == null) return Style.NUMBER;
        String tokens = format.toLowerCase(Locale.ROOT).replaceAll("\"[^\"]*\"|\\\\.|\\[[^]]*\\]","");
        boolean date = tokens.contains("y") || tokens.contains("d");
        boolean time = tokens.contains("h") || tokens.contains("s");
        return date ? (time ? Style.DATE_TIME : Style.DATE) : (time ? Style.TIME : Style.NUMBER);
    }

    private static List<Element> children(Element root, String tag) {
        List<Element> selected = new ArrayList<>();
        for (Node child = root.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && tag.equals(element.getLocalName())) selected.add(element);
        }
        return selected;
    }

    private static List<Element> descendants(Node root, String tag) {
        var nodes = root instanceof Document doc ? doc.getElementsByTagNameNS("*",tag)
            : ((Element)root).getElementsByTagNameNS("*",tag);
        var elements = new ArrayList<Element>(nodes.getLength());
        for (int index=0;index<nodes.getLength();index++) elements.add((Element)nodes.item(index));
        return elements;
    }

    private static String richText(Element root) {
        var text = new StringBuilder();
        for (Element node : descendants(root,"t")) {
            if (!"rPh".equals(node.getParentNode().getLocalName())) text.append(node.getTextContent());
        }
        return text.toString();
    }

    private static int columnIndex(String name) {
        int value = 0;
        for (int index=0;index<name.length();index++) value = value*26 + name.charAt(index)-'A'+1;
        return value-1;
    }

    private static String columnName(int index) {
        var result = new StringBuilder();
        for (int value=index+1;value>0;value=(value-1)/26) result.append((char)('A'+(value-1)%26));
        return result.reverse().toString();
    }

    private record SheetRow(int number, Map<Integer,String> values) { }
    private enum Style { NUMBER, DATE, TIME, DATE_TIME }
    private static final class Bound { private int rows; private int cells; }
}

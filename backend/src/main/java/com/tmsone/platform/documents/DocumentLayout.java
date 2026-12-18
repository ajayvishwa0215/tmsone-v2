package com.tmsone.platform.documents;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record DocumentLayout(String paperSize, String orientation, int marginTop, int marginRight,
        int marginBottom, int marginLeft, int fontSizePt, int columns, String logoData, List<Block> blocks,
        List<BodySection> bodySections) {
    private static final int MAX_BLOCKS = 48;
    private static final int MAX_LOGO_BYTES = 512 * 1024;
    private static final int MAX_LOGO_SIDE = 1024;
    private static final int MAX_IMAGE_OVERRIDES = 4;
    private static final int MAX_LAYOUT_IMAGE_BYTES = 2 * 1024 * 1024;
    private static final String PNG = "data:image/png;base64,";
    private static final String JPEG = "data:image/jpeg;base64,";
    private static final Set<String> KINDS = Set.of("CONTENT", "TEXT", "FIELD", "LOGO", "PAGE_BREAK",
        "LINE", "BOX", "LINK", "SIGNATURE", "TABLE");
    private static final Set<String> FORMATS = Set.of("DEFAULT", "DATE_SHORT", "DATE_LONG", "DATE_ISO",
        "NUMBER_0", "NUMBER_2", "CURRENCY");
    private static final Set<String> POSITIONS = Set.of("FLOW", "RELATIVE", "ABSOLUTE", "ANCHORED");
    private static final BigDecimal MIN_SIZE_MM = BigDecimal.valueOf(1);

    public record Block(String kind, Integer span, String align, String style, Integer fontSizePt, String textEn,
            String textAr, String field, String format, Condition visibleWhen, String imageData, Integer columnStart,
            Boolean startsRow, String id, String positionMode, BigDecimal xMm, BigDecimal yMm, BigDecimal widthMm,
            BigDecimal heightMm, String anchorId, String whenEmpty, String fontFamily, String linkUrl, String tableSection,
            List<String> tableFields) {
        public Block(String kind, Integer span, String align, String style, Integer fontSizePt, String textEn,
                String textAr, String field, String format, Condition visibleWhen, String imageData) {
            this(kind, span, align, style, fontSizePt, textEn, textAr, field, format, visibleWhen, imageData, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        }

        public Block(String kind, Integer span, String align, String style, Integer fontSizePt, String textEn,
                String textAr, String field, String format, Condition visibleWhen) {
            this(kind, span, align, style, fontSizePt, textEn, textAr, field, format, visibleWhen, null);
        }
    }

    public record Condition(String field, String operator, String value) { }

    public record BodySection(String key, List<BodyField> fields) { }

    public record BodyField(String key, String textEn, String textAr, Integer row, Integer column) { }

    public static DocumentLayout defaults() {
        return new DocumentLayout("A4", "PORTRAIT", 14, 13, 17, 13, 9, 1, null,
            List.of(new Block("CONTENT", 1, "START", "NORMAL", null, null, null, null, "DEFAULT", null)), null);
    }

    public static DocumentLayout validate(DocumentLayout layout, Set<String> fieldKeys,
            List<TmsOnePdf.BodySection> bodyCatalog) {
        if (layout == null) throw bad("A document layout is required");
        choice(layout.paperSize(), Set.of("A4", "LETTER", "LEGAL"), "paper size");
        choice(layout.orientation(), Set.of("PORTRAIT", "LANDSCAPE"), "orientation");
        range(layout.marginTop(), 6, 40, "top margin");
        range(layout.marginRight(), 6, 40, "right margin");
        range(layout.marginBottom(), 6, 40, "bottom margin");
        range(layout.marginLeft(), 6, 40, "left margin");
        range(layout.fontSizePt(), 8, 16, "document font size");
        range(layout.columns(), 1, 2, "number of columns");
        if (layout.blocks() == null || layout.blocks().isEmpty() || layout.blocks().size() > MAX_BLOCKS) {
            throw bad("Use between 1 and " + MAX_BLOCKS + " layout blocks");
        }

        String logoData = normalizeLogo(layout.logoData());
        var blocks = new ArrayList<Block>();
        var ids = new HashSet<String>();
        var anchors = new HashSet<String>();
        int contentBlocks = 0;
        int overrides = 0;
        boolean canBreak = false;
        for (Block block : layout.blocks()) {
            if (block == null) throw bad("Every layout block must be defined");
            if (block.imageData() != null && !block.imageData().isBlank() && ++overrides > MAX_IMAGE_OVERRIDES) {
                throw bad("Use up to " + MAX_IMAGE_OVERRIDES + " image blocks with their own artwork");
            }
            var valid = validateBlock(block, layout, logoData != null, fieldKeys, bodyCatalog);
            if (valid.id() != null && !ids.add(valid.id())) throw bad("Use each layout block ID once");
            if (valid.anchorId() != null && !anchors.contains(valid.anchorId())) {
                throw bad("Select an earlier full-width block on the same page as the anchor");
            }
            switch (valid.kind()) {
                case "CONTENT" -> {
                    contentBlocks++;
                    anchors.add("content");
                }
                case "PAGE_BREAK" -> {
                    if (!canBreak) throw bad("Place each page break between document blocks");
                    anchors.clear();
                }
                default -> { }
            }
            if (valid.id() != null && valid.span() == layout.columns() && valid.positionMode() == null
                    && !"PAGE_BREAK".equals(valid.kind()) && valid.visibleWhen() == null && !"HIDE".equals(valid.whenEmpty())) {
                anchors.add(valid.id());
            }
            blocks.add(valid);
            canBreak = !"PAGE_BREAK".equals(valid.kind());
        }
        if (!canBreak) throw bad("Place each page break between document blocks");
        if (contentBlocks != 1) throw bad("Keep exactly one source document block");
        var validated = new DocumentLayout(layout.paperSize(), layout.orientation(), layout.marginTop(), layout.marginRight(),
            layout.marginBottom(), layout.marginLeft(), layout.fontSizePt(), layout.columns(), logoData, List.copyOf(blocks),
            validateBody(layout.bodySections(), bodyCatalog));
        int imageBytes = validated.imageUris().stream().mapToInt(DocumentLayout::imageBytes).sum();
        if (imageBytes > MAX_LAYOUT_IMAGE_BYTES) throw bad("Total embedded artwork exceeds 2 MB. Use smaller images");
        return validated;
    }

    private static List<BodySection> validateBody(List<BodySection> sections, List<TmsOnePdf.BodySection> catalog) {
        if (sections == null || sections.isEmpty()) return null;
        if (sections.size() > catalog.size()) throw bad("Use only the sections available for this transaction body");
        var available = catalog.stream().collect(Collectors.toMap(TmsOnePdf.BodySection::key, Function.identity()));
        var seen = new HashSet<String>();
        var validated = new ArrayList<BodySection>();
        for (BodySection section : sections) {
            if (section == null || section.key() == null || !available.containsKey(section.key())) {
                throw bad("Select a transaction body section for this document type");
            }
            if (!seen.add(section.key())) throw bad("Use each transaction body section once");
            validated.add(new BodySection(section.key(), validateBodyFields(section.fields(), available.get(section.key()))));
        }
        return List.copyOf(validated);
    }

    private static List<BodyField> validateBodyFields(List<BodyField> fields, TmsOnePdf.BodySection section) {
        if (fields == null || fields.size() > section.fields().size()) {
            throw bad("Use only the fields available in " + section.en());
        }
        var available = section.fields().stream().collect(Collectors.toMap(TmsOnePdf.BodyField::key, Function.identity()));
        var seen = new HashSet<String>();
        boolean positioned = fields.stream().anyMatch(field -> field != null && (field.row() != null || field.column() != null));
        if (positioned && !"DETAILS".equals(section.kind())) {
            throw bad("Reorder table columns without assigning individual cell positions");
        }
        var slots = new HashSet<Integer>();
        var validated = new ArrayList<BodyField>();
        for (BodyField field : fields) {
            if (field == null || field.key() == null || !available.containsKey(field.key())) {
                throw bad("Select an available field in " + section.en());
            }
            if (!seen.add(field.key())) throw bad("Use each field once in " + section.en());
            String textEn = text(field.textEn(), 180, "English field label");
            String textAr = text(field.textAr(), 180, "Arabic field label");
            if (available.get(field.key()).required() && (textEn != null || textAr != null)) {
                throw bad("Keep the standard label for " + available.get(field.key()).en());
            }
            if (positioned) {
                if (field.row() == null || field.column() == null) {
                    throw bad("Provide a row and column for each field in " + section.en());
                }
                range(field.row(), 1, section.fields().size() + 2, "field row");
                range(field.column(), 1, 2, "field column");
                if (!slots.add((field.row() - 1) * 2 + field.column())) {
                    throw bad("Use each position once in " + section.en());
                }
            }
            validated.add(new BodyField(field.key(), textEn, textAr, field.row(), field.column()));
        }
        for (var field : section.fields()) {
            if (field.required() && !seen.contains(field.key())) throw bad("Keep the required field " + field.en());
        }
        return List.copyOf(validated);
    }

    Set<String> imageUris() {
        var images = new HashSet<String>();
        if (logoData != null) images.add(logoData);
        for (Block block : blocks) {
            if (block.imageData() != null) images.add(block.imageData());
        }
        return images;
    }

    private static int imageBytes(String uri) {
        int padding = uri.endsWith("==") ? 2 : uri.endsWith("=") ? 1 : 0;
        return (uri.length() - PNG.length()) / 4 * 3 - padding;
    }

    private static Block validateBlock(Block block, DocumentLayout layout, boolean logo, Set<String> fieldKeys,
            List<TmsOnePdf.BodySection> bodyCatalog) {
        int columns = layout.columns();
        String kind = choice(block.kind(), KINDS, "block type");
        boolean fullWidth = "CONTENT".equals(kind) || "PAGE_BREAK".equals(kind);
        if (fullWidth && block.visibleWhen() != null) {
            throw bad("The source document and page breaks always print");
        }
        String mode = choice(or(block.positionMode(), "FLOW"), POSITIONS, "position mode");
        boolean flow = "FLOW".equals(mode);
        if (fullWidth && !flow) throw bad("Keep the transaction body and page breaks in the page flow");
        if ("TABLE".equals(kind) && "ABSOLUTE".equals(mode)) throw bad("Keep the related records table in the page flow");
        int span = fullWidth || !flow || "TABLE".equals(kind) ? columns : block.span() == null ? 1 : block.span();
        range(span, 1, columns, "block span");
        Integer columnStart = span == columns ? null : block.columnStart();
        if (columnStart != null) range(columnStart, 1, columns, "block column");
        Boolean startsRow = span < columns && Boolean.TRUE.equals(block.startsRow()) ? Boolean.TRUE : null;
        String align = choice(or(block.align(), "START"), Set.of("START", "CENTER", "END"), "alignment");
        String style = choice(or(block.style(), "NORMAL"), Set.of("NORMAL", "BOLD", "ITALIC"), "text style");
        if (block.fontSizePt() != null) range(block.fontSizePt(), 8, 24, "block font size");
        String textEn = text(block.textEn(), "FIELD".equals(kind) ? 180 : 2000, "English block text");
        String textAr = text(block.textAr(), "FIELD".equals(kind) ? 180 : 2000, "Arabic block text");
        if ("TEXT".equals(kind) && textEn == null && textAr == null) throw bad("Enter text for the text block");
        String imageData = null;
        if ("LOGO".equals(kind)) {
            imageData = normalizeLogo(block.imageData());
            if (!logo && imageData == null) throw bad("Upload a default logo or choose an image for this block");
        } else if (block.imageData() != null && !block.imageData().isBlank()) {
            throw bad("Artwork belongs in an image block");
        }
        String field = "FIELD".equals(kind) || "SIGNATURE".equals(kind) && block.field() != null
            ? field(block.field(), fieldKeys) : null;
        String format = "FIELD".equals(kind) ? choice(or(block.format(), "DEFAULT"), FORMATS, "field format") : "DEFAULT";
        Condition condition = block.visibleWhen();
        if (condition != null) {
            String operator = choice(condition.operator(), Set.of("PRESENT", "EMPTY", "EQUALS"), "visibility operator");
            String value = "EQUALS".equals(operator) ? text(condition.value(), 180, "condition value") : null;
            if ("EQUALS".equals(operator) && value == null) throw bad("Enter a value for the equals condition");
            condition = new Condition(field(condition.field(), fieldKeys), operator, value);
        }
        String id = identifier(block.id(), "block ID");
        if ("content".equals(id) && !"CONTENT".equals(kind)) throw bad("The transaction body uses the reserved content ID");
        String anchorId = "ANCHORED".equals(mode) ? identifier(block.anchorId(), "anchor ID") : null;
        if ("ANCHORED".equals(mode) && anchorId == null) throw bad("Select an anchor for the anchored block");
        String whenEmpty = block.whenEmpty() == null || !"FIELD".equals(kind) ? null
            : choice(block.whenEmpty(), Set.of("KEEP_SPACE", "HIDE"), "empty field behavior");
        BigDecimal x = fullWidth || flow ? null : millimetres(block.xMm(), "horizontal position", false);
        BigDecimal y = fullWidth || flow ? null : millimetres(block.yMm(), "vertical position", "RELATIVE".equals(mode));
        BigDecimal width = fullWidth ? null : millimetres(block.widthMm(), "width", false);
        BigDecimal height = fullWidth ? null : millimetres(block.heightMm(), "height", false);
        if (!flow) {
            x = x == null ? BigDecimal.ZERO : x;
            y = y == null ? "ANCHORED".equals(mode) ? BigDecimal.valueOf(4) : BigDecimal.ZERO : y;
        }
        if ("ABSOLUTE".equals(mode) && (width == null || height == null)) {
            throw bad("Set a width and height for exact positioning");
        }
        validateDimensions(layout, span, x, y, width, height);
        var elements = DocumentElements.validate(kind, block.linkUrl(), block.fontFamily(), block.tableSection(),
            block.tableFields(), bodyCatalog);
        return new Block(kind, span, align, style, block.fontSizePt(), textEn, textAr, field, format, condition, imageData,
            columnStart, startsRow, id, flow ? null : mode, x, y, width, height, anchorId, whenEmpty,
            elements.fontFamily(), elements.linkUrl(), elements.tableSection(), elements.tableFields());
    }

    private static final Map<String, List<BigDecimal>> PAPER_MM = Map.of(
        "A4", List.of(BigDecimal.valueOf(210), BigDecimal.valueOf(297)),
        "LETTER", List.of(BigDecimal.valueOf(215.9), BigDecimal.valueOf(279.4)),
        "LEGAL", List.of(BigDecimal.valueOf(215.9), BigDecimal.valueOf(355.6)));

    BigDecimal printableWidth() {
        return PAPER_MM.get(paperSize).get("LANDSCAPE".equals(orientation) ? 1 : 0)
            .subtract(BigDecimal.valueOf(marginLeft + marginRight));
    }

    private static void validateDimensions(DocumentLayout layout, int span, BigDecimal x, BigDecimal y,
            BigDecimal width, BigDecimal height) {
        BigDecimal usableWidth = layout.printableWidth();
        if (span < layout.columns()) usableWidth = usableWidth.divide(BigDecimal.valueOf(2)).subtract(BigDecimal.valueOf(2));
        BigDecimal usableHeight = PAPER_MM.get(layout.paperSize()).get("LANDSCAPE".equals(layout.orientation()) ? 0 : 1)
            .subtract(BigDecimal.valueOf(layout.marginTop() + layout.marginBottom()));
        BigDecimal left = x == null ? BigDecimal.ZERO : x;
        BigDecimal top = y == null ? BigDecimal.ZERO : y.abs();
        BigDecimal sizedWidth = width == null ? MIN_SIZE_MM : width;
        BigDecimal sizedHeight = height == null ? MIN_SIZE_MM : height;
        if (sizedWidth.compareTo(MIN_SIZE_MM) < 0 || sizedHeight.compareTo(MIN_SIZE_MM) < 0
                || left.add(sizedWidth).compareTo(usableWidth) > 0 || top.add(sizedHeight).compareTo(usableHeight) > 0) {
            throw bad("Keep the block within its printable width and height");
        }
    }

    private static BigDecimal millimetres(BigDecimal value, String label, boolean signed) {
        if (value == null) return null;
        if ((!signed && value.signum() < 0) || value.abs().compareTo(BigDecimal.valueOf(356)) > 0
                || value.stripTrailingZeros().scale() > 2) {
            throw bad("Enter a valid " + label + " in millimetres, with up to two decimal places");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY).stripTrailingZeros();
    }

    private static String identifier(String value, String label) {
        if (value == null) return null;
        if (!value.matches("[A-Za-z0-9_-]{1,64}")) throw bad("Enter a valid " + label);
        return value;
    }

    private static String normalizeLogo(String value) {
        if (value == null || value.isBlank()) return null;
        String prefix = value.startsWith(PNG) ? PNG : value.startsWith(JPEG) ? JPEG : "";
        if (prefix.isEmpty() || value.length() - prefix.length() > ((MAX_LOGO_BYTES + 2) / 3) * 4) {
            throw bad("Use a PNG or JPEG logo no larger than 512 KB");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(value.substring(prefix.length()));
            if (bytes.length == 0 || bytes.length > MAX_LOGO_BYTES) throw bad("Use a logo no larger than 512 KB");
            BufferedImage logo = readLogo(bytes, prefix.equals(PNG) ? "png" : "jpeg");
            var normalized = new BufferedImage(logo.getWidth(), logo.getHeight(), BufferedImage.TYPE_INT_ARGB);
            var graphics = normalized.createGraphics();
            try {
                graphics.drawImage(logo, 0, 0, null);
            } finally {
                graphics.dispose();
            }
            try (var output = new ByteArrayOutputStream()) {
                ImageIO.write(normalized, "png", output);
                if (output.size() > MAX_LOGO_BYTES) throw bad("Processed logo exceeds 512 KB. Use a smaller image");
                return PNG + Base64.getEncoder().encodeToString(output.toByteArray());
            }
        } catch (IOException | IllegalArgumentException error) {
            throw bad("The logo could not be read. Upload a valid PNG or JPEG");
        }
    }

    private static BufferedImage readLogo(byte[] bytes, String format) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw bad("Upload a valid PNG or JPEG logo");
            var reader = readers.next();
            try {
                if (!format.equals(reader.getFormatName().toLowerCase(Locale.ROOT))) throw bad("Logo format does not match the file");
                reader.setInput(input, true, true);
                range(reader.getWidth(0), 1, MAX_LOGO_SIDE, "logo width in pixels");
                range(reader.getHeight(0), 1, MAX_LOGO_SIDE, "logo height in pixels");
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static String choice(String value, Set<String> allowed, String label) {
        if (value == null || !allowed.contains(value)) throw bad("Select a supported " + label);
        return value;
    }

    private static String field(String value, Set<String> allowed) {
        if (value == null || !allowed.contains(value)) throw bad("Select a transaction field for this document type");
        return value;
    }

    private static void range(int value, int min, int max, String label) {
        if (value < min || value > max) throw bad("The " + label + " must be between " + min + " and " + max);
    }

    private static String text(String value, int length, String label) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.strip();
        if (trimmed.length() > length) throw bad("The " + label + " must contain at most " + length + " characters");
        return trimmed;
    }

    private static String or(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}

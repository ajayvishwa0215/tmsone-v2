package com.tmsone.platform.documents;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

final class DocumentLayoutRenderer {
    private DocumentLayoutRenderer() { }

    static String styles(DocumentLayout layout) {
        return """
            @page { size: %s %s; margin: %dmm %dmm %dmm %dmm; }
            body { font-size: %dpt; }
            .rw-layout-block { padding: 3pt 0; page-break-inside: avoid; }
            .rw-layout-grid { margin: 0; -fs-table-paginate: auto; page-break-inside: avoid; }
            .rw-layout-grid > tbody > tr > td { width: 50%%; border: 0; padding: 0 5pt 0 0; }
            html[dir="rtl"] .rw-layout-grid > tbody > tr > td { padding: 0 0 0 5pt; }
            .rw-layout-label { display: block; font-size: 85%%; color: #345877; }
            .rw-layout-value { margin: 0; }
            .rw-layout-page-break { page-break-before: always; }
            .rw-layout-fixed-zone { position: relative; page-break-inside: avoid; }
            .rw-layout-fixed { position: absolute; box-sizing: border-box; padding: 0; overflow: hidden; }
            .rw-layout-flex { box-sizing: border-box; }
            """.formatted(layout.paperSize().toLowerCase(Locale.ROOT), layout.orientation().toLowerCase(Locale.ROOT),
                layout.marginTop(), layout.marginRight(), layout.marginBottom(), layout.marginLeft(), layout.fontSizePt())
            + (layout.blocks().stream().anyMatch(block -> block.positionMode() != null || block.widthMm() != null)
                ? "\nbody { margin: 0; }\n" : "");
    }

    static String content(DocumentLayout layout, boolean rtl, Map<String,Object> values,
            Map<String,TmsOnePdf.Field> fields, String source, Function<DocumentLayout.Block,String> tables) {
        if (layout.blocks().stream().noneMatch(block -> positioned(block, "ABSOLUTE"))) {
            return flow(layout, layout.blocks(), rtl, values, fields, source, tables);
        }
        var output = new StringBuilder();
        var page = new ArrayList<DocumentLayout.Block>();
        for (var block : layout.blocks()) {
            if ("PAGE_BREAK".equals(block.kind())) {
                append(output, renderPage(layout, page, rtl, values, fields, source, tables), !output.isEmpty());
                page.clear();
            } else {
                page.add(block);
            }
        }
        append(output, renderPage(layout, page, rtl, values, fields, source, tables), !output.isEmpty());
        return output.toString();
    }

    private static String renderPage(DocumentLayout layout, List<DocumentLayout.Block> blocks, boolean rtl,
            Map<String,Object> values, Map<String,TmsOnePdf.Field> fields, String source,
            Function<DocumentLayout.Block,String> tables) {
        StringBuilder fixed = new StringBuilder();
        BigDecimal height = BigDecimal.ZERO;
        for (var block : blocks) {
            if (!positioned(block, "ABSOLUTE") || !visible(block, values)) continue;
            fixed.append(renderBlock(block, layout, rtl, values, fields, tables));
            height = height.max(block.yMm().add(block.heightMm()));
        }
        String laidOut = flow(layout, blocks, rtl, values, fields, source, tables);
        return fixed.isEmpty() ? laidOut : "<div class=\"rw-layout-fixed-zone\" style=\"height:" + mm(height)
            + "\">" + fixed + "</div>" + laidOut;
    }

    private static String flow(DocumentLayout layout, List<DocumentLayout.Block> blocks, boolean rtl,
            Map<String,Object> values, Map<String,TmsOnePdf.Field> fields, String source,
            Function<DocumentLayout.Block,String> tables) {
        StringBuilder output = new StringBuilder();
        List<String> cells = new ArrayList<>(2);
        var anchored = new LinkedHashMap<String,List<DocumentLayout.Block>>();
        for (var block : blocks) {
            if (positioned(block, "ANCHORED") && visible(block, values)) {
                anchored.computeIfAbsent(block.anchorId(), key -> new ArrayList<>()).add(block);
            }
        }
        boolean pageBreak = false;
        for (var block : blocks) {
            if (positioned(block, "ABSOLUTE") || positioned(block, "ANCHORED")) continue;
            if (!cells.isEmpty() && (Boolean.TRUE.equals(block.startsRow()) || Integer.valueOf(1).equals(block.columnStart()))) {
                appendRow(output, cells, pageBreak);
                pageBreak = false;
            }
            if (!visible(block, values)) continue;
            if ("PAGE_BREAK".equals(block.kind())) {
                if (!cells.isEmpty()) appendRow(output, cells, pageBreak);
                pageBreak = !output.isEmpty();
                continue;
            }
            String markup = "CONTENT".equals(block.kind()) ? source : renderBlock(block, layout, rtl, values, fields, tables);
            if (!cells.isEmpty() && block.span() == layout.columns()) {
                appendRow(output, cells, pageBreak);
                pageBreak = false;
            }
            if (block.span() == layout.columns()) {
                append(output, markup, pageBreak);
                pageBreak = false;
                if ("CONTENT".equals(block.kind())) {
                    appendAnchored(output, anchored.get("content"), layout, rtl, values, fields, tables);
                }
                if (block.id() != null && !"content".equals(block.id())) {
                    appendAnchored(output, anchored.get(block.id()), layout, rtl, values, fields, tables);
                }
            } else {
                if (cells.isEmpty() && Integer.valueOf(2).equals(block.columnStart())) cells.add("");
                cells.add(markup);
                if (cells.size() == layout.columns()) {
                    appendRow(output, cells, pageBreak);
                    pageBreak = false;
                }
            }
        }
        if (!cells.isEmpty()) appendRow(output, cells, pageBreak);
        return output.toString();
    }

    private static void appendAnchored(StringBuilder output, List<DocumentLayout.Block> blocks, DocumentLayout layout,
            boolean rtl, Map<String,Object> values, Map<String,TmsOnePdf.Field> fields, Function<DocumentLayout.Block,String> tables) {
        if (blocks == null) return;
        for (var block : blocks) output.append(renderBlock(block, layout, rtl, values, fields, tables));
    }

    private static void appendRow(StringBuilder output, List<String> cells, boolean pageBreak) {
        String row = "<table class=\"rw-layout-grid\"><tbody><tr><td>" + cells.getFirst() + "</td><td>"
            + (cells.size() == 2 ? cells.get(1) : "") + "</td></tr></tbody></table>";
        append(output, row, pageBreak);
        cells.clear();
    }

    private static void append(StringBuilder output, String content, boolean pageBreak) {
        if (content.isEmpty()) return;
        if (pageBreak) output.append("<div class=\"rw-layout-page-break\">");
        output.append(content);
        if (pageBreak) output.append("</div>");
    }

    private static String renderBlock(DocumentLayout.Block block, DocumentLayout layout, boolean rtl,
            Map<String,Object> values, Map<String,TmsOnePdf.Field> fields, Function<DocumentLayout.Block,String> tables) {
        String alignment = switch (block.align()) {
            case "CENTER" -> "center";
            case "END" -> rtl ? "left" : "right";
            default -> rtl ? "right" : "left";
        };
        String typography = switch (block.style()) {
            case "BOLD" -> "font-weight:bold;";
            case "ITALIC" -> "font-style:italic;";
            default -> "";
        };
        if (block.fontSizePt() != null) typography += "font-size:" + block.fontSizePt() + "pt;";
        if (block.fontFamily() != null) {
            typography += switch (block.fontFamily()) {
                case "SERIF" -> "font-family:'tmsOne.ai Serif','tmsOne.ai Sans';";
                case "MONO" -> "font-family:'tmsOne.ai Mono','tmsOne.ai Sans';";
                default -> "font-family:'tmsOne.ai Sans';";
            };
        }
        String label = localizedText(block, rtl);
        String markup = switch (block.kind()) {
            case "TEXT" -> "<p class=\"rw-layout-value\">" + TmsOnePdf.escape(label) + "</p>";
            case "FIELD" -> mappedField(block, rtl, values, fields, label);
            case "LOGO" -> block.imageData() == null ? image(layout.logoData(), rtl ? "شعار الشركة" : "Company logo", block)
                : image(block.imageData(), rtl ? "رسم توضيحي" : "Artwork", block);
            case "LINE", "BOX", "LINK", "SIGNATURE", "TABLE" -> DocumentElements.render(block, rtl, values, label, tables);
            default -> throw new IllegalStateException("Unexpected document layout block");
        };
        boolean fixed = positioned(block, "ABSOLUTE");
        boolean advanced = block.positionMode() != null || block.widthMm() != null || block.heightMm() != null;
        String className = fixed ? " rw-layout-fixed" : advanced ? " rw-layout-flex" : "";
        String geometry = dimensions(block, layout, rtl, fixed);
        String hidden = "KEEP_SPACE".equals(block.whenEmpty()) && empty(values.get(block.field())) ? "visibility:hidden;" : "";
        String blockClass = "TABLE".equals(block.kind()) ? "rw-layout-records" : "rw-layout-block";
        return "<div class=\"" + blockClass + className + "\" style=\"text-align:" + alignment + ";" + typography + geometry
            + hidden + "\">" + markup + "</div>";
    }

    private static String dimensions(DocumentLayout.Block block, DocumentLayout layout, boolean rtl, boolean fixed) {
        var geometry = new StringBuilder();
        String start = rtl ? "right" : "left";
        BigDecimal width = block.widthMm();
        if (fixed) {
            geometry.append(start).append(':').append(mm(block.xMm())).append(";top:").append(mm(block.yMm())).append(';');
        } else if (block.xMm() != null) {
            geometry.append("margin-").append(start).append(':').append(mm(block.xMm())).append(';');
            if (width == null) width = layout.printableWidth().subtract(block.xMm());
            if (block.yMm().signum() >= 0) {
                geometry.append("padding-top:").append(mm(block.yMm())).append(';');
            } else {
                geometry.append("margin-bottom:").append(mm(block.yMm().abs())).append(';');
            }
        }
        if (width != null) geometry.append("width:").append(mm(width)).append(';');
        if (block.heightMm() != null) {
            geometry.append(fixed ? "height:" : "min-height:").append(mm(block.heightMm())).append(';');
        }
        return geometry.toString();
    }

    private static String mm(BigDecimal amount) {
        return amount.toPlainString() + "mm";
    }

    private static boolean positioned(DocumentLayout.Block block, String mode) {
        return mode.equals(block.positionMode());
    }

    private static boolean visible(DocumentLayout.Block block, Map<String,Object> values) {
        return visible(block.visibleWhen(), values) && !("HIDE".equals(block.whenEmpty()) && empty(values.get(block.field())));
    }

    private static boolean empty(Object value) {
        return value == null || value.toString().isBlank();
    }

    private static String mappedField(DocumentLayout.Block block, boolean rtl, Map<String,Object> values,
            Map<String,TmsOnePdf.Field> fields, String override) {
        TmsOnePdf.Field field = fields.get(block.field());
        String label = override != null ? override : field == null ? null : field.label(rtl);
        Object value = format(values.get(block.field()), block.format(), rtl, values);
        String heading = label == null ? "" : "<strong class=\"rw-layout-label\">" + TmsOnePdf.escape(label) + "</strong>";
        String direction = rtl && TmsOnePdf.isLeftToRight(value) ? " dir=\"ltr\"" : "";
        return heading + "<p class=\"rw-layout-value\"" + direction + ">" + TmsOnePdf.escape(value) + "</p>";
    }

    private static String localizedText(DocumentLayout.Block block, boolean rtl) {
        String preferred = rtl ? block.textAr() : block.textEn();
        return preferred == null ? rtl ? block.textEn() : block.textAr() : preferred;
    }

    private static String image(String data, String description, DocumentLayout.Block block) {
        int comma = data.indexOf(',');
        // The validated PNG contains width and height in its fixed IHDR header.
        byte[] header = Base64.getDecoder().decode(data.substring(comma + 1, comma + 33));
        var dimensions = ByteBuffer.wrap(header, 16, 8);
        int width = dimensions.getInt();
        int height = dimensions.getInt();
        double widthLimit = block.widthMm() == null ? 164 : block.widthMm().doubleValue() * 96 / 25.4;
        double heightLimit = block.heightMm() == null ? 68 : block.heightMm().doubleValue() * 96 / 25.4;
        double scale = Math.min(widthLimit / width, heightLimit / height);
        return "<img alt=\"" + TmsOnePdf.escape(description) + "\" src=\"" + TmsOnePdf.escape(data)
            + "\" width=\"" + Math.max(1, Math.round(width * scale)) + "\" height=\"" + Math.max(1, Math.round(height * scale)) + "\" />";
    }

    private static boolean visible(DocumentLayout.Condition condition, Map<String,Object> values) {
        if (condition == null) return true;
        Object value = values.get(condition.field());
        String text = value == null ? null : value.toString().strip();
        boolean present = text != null && !text.isEmpty();
        return switch (condition.operator()) {
            case "PRESENT" -> present;
            case "EMPTY" -> !present;
            case "EQUALS" -> present && text.equals(condition.value());
            default -> false;
        };
    }

    private static Object format(Object value, String format, boolean rtl, Map<String,Object> values) {
        if (value == null || "DEFAULT".equals(format)) return value;
        Locale locale = Locale.forLanguageTag(rtl ? "ar" : "en-GB");
        if (format.startsWith("DATE_")) {
            LocalDate date = localDate(value, values.get("timezone"));
            if (date == null) return value;
            return switch (format) {
                case "DATE_SHORT" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date);
                case "DATE_LONG" -> DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(date);
                default -> date.format(DateTimeFormatter.ISO_LOCAL_DATE);
            };
        }
        String number = numeric(value, locale, "NUMBER_0".equals(format) ? 0 : 2);
        if (number == null) return value;
        Object currency = values.get("currency");
        return "CURRENCY".equals(format) && currency != null ? currency + " " + number : number;
    }

    private static LocalDate localDate(Object value, Object timezone) {
        return switch (value) {
            case LocalDate date -> date;
            case LocalDateTime date -> date.toLocalDate();
            case OffsetDateTime date -> date.toLocalDate();
            case ZonedDateTime date -> date.toLocalDate();
            case Instant date -> date.atZone(ZoneId.of(timezone == null ? "UTC" : timezone.toString())).toLocalDate();
            case java.sql.Date date -> date.toLocalDate();
            case java.sql.Timestamp date -> date.toLocalDateTime().toLocalDate();
            default -> parseLocalDate(value.toString());
        };
    }

    private static LocalDate parseLocalDate(String value) {
        if (value.length() < 10 || (value.length() > 10 && value.charAt(10) != 'T' && value.charAt(10) != ' ')) return null;
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (java.time.DateTimeException error) {
            return null;
        }
    }

    private static String numeric(Object value, Locale locale, int decimals) {
        try {
            var number = new BigDecimal(value.toString());
            NumberFormat format = NumberFormat.getNumberInstance(locale);
            format.setMinimumFractionDigits(decimals);
            format.setMaximumFractionDigits(decimals);
            format.setRoundingMode(RoundingMode.HALF_UP);
            return format.format(number);
        } catch (NumberFormatException error) {
            return null;
        }
    }
}

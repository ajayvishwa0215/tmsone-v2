package com.tmsone.platform.analytics;

import com.tmsone.platform.analytics.AnalyticsReportCatalog.Column;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class AnalyticsWorkbook {
    private AnalyticsWorkbook() { }

    public record Heading(String title, String titleAr, int width, String kind) {
        public Heading(String title, String titleAr, int width) {
            this(title,titleAr,width,"TEXT");
        }
    }

    public record Sheet(String title, String titleAr, List<Heading> headings, Iterable<List<String>> rows,
                        boolean filter, List<String> notes) { }

    private record Worksheet(String title, String file, List<Column> columns, List<Heading> widths,
                             Consumer<Consumer<List<String>>> rows, boolean filter, boolean freezeHeader,
                             List<String> notes) { }

    private static final String STYLES = """
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <numFmts count="1"><numFmt numFmtId="164" formatCode="yyyy-mm-dd"/></numFmts>
          <fonts count="2">
            <font><sz val="10"/><color rgb="FF233B50"/><name val="Arial"/></font>
            <font><b/><sz val="10"/><color rgb="FF233B50"/><name val="Arial"/></font>
          </fonts>
          <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>
            <fill><patternFill patternType="solid"><fgColor rgb="FFE7EEF5"/><bgColor indexed="64"/></patternFill></fill>
          </fills>
          <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
          <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
          <cellXfs count="5">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
            <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
            <xf numFmtId="4" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment vertical="center"/></xf>
            <xf numFmtId="10" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment vertical="center"/></xf>
            <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyAlignment="1"><alignment vertical="center"/></xf>
          </cellXfs>
          <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
        </styleSheet>
        """;
    private static final String TEMPLATE_STYLES = STYLES.replace("<name val=\"Arial\"/>","<name val=\"Inter\"/>");

    public static void writeText(OutputStream output, List<Heading> headings, boolean arabic,
                                 Iterable<List<String>> rows) {
        writeTextRows(output,headings,arabic,rows::forEach);
    }

    public static void writeTextRows(OutputStream output, List<Heading> headings, boolean arabic,
                                     Consumer<Consumer<List<String>>> rows) {
        var columns = headings.stream().map(heading -> new Column("", heading.title(), heading.titleAr(), "TEXT")).toList();
        writeWorkbook(output,List.of(new Worksheet("Report","report.xml",columns,headings,rows,true,true,List.of())),arabic,null);
    }

    static void write(OutputStream output, List<Column> columns, boolean arabic, Consumer<Consumer<List<String>>> rows) {
        writeWorkbook(output,List.of(new Worksheet("Report","report.xml",columns,List.of(),rows,false,false,List.of())),arabic,null);
    }

    public static void writeSheets(OutputStream output, List<Sheet> sheets, boolean arabic) {
        writeSheets(output,sheets,arabic,false);
    }

    public static void writeTemplate(OutputStream output, List<Sheet> sheets, boolean arabic) {
        writeSheets(output,sheets,arabic,true);
    }

    private static void writeSheets(OutputStream output, List<Sheet> sheets, boolean arabic, boolean template) {
        var worksheets = new java.util.ArrayList<Worksheet>();
        for (Sheet sheet : sheets) {
            var columns = sheet.headings().stream()
                .map(heading -> new Column("",heading.title(),heading.titleAr(),heading.kind())).toList();
            worksheets.add(new Worksheet(arabic?sheet.titleAr():sheet.title(),"sheet"+(worksheets.size()+1)+".xml",
                columns,sheet.headings(),sheet.rows()::forEach,!template && sheet.filter(),
                template || sheet.filter(),sheet.notes()));
        }
        writeWorkbook(output,worksheets,arabic,template ? TEMPLATE_STYLES : STYLES);
    }

    private static void writeWorkbook(OutputStream output, List<Worksheet> sheets, boolean arabic, String styles) {
        try (var workbook = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            var contentTypes = new StringBuilder("""
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                """);
            entry(workbook,"_rels/.rels","""
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"
                    Target="xl/workbook.xml"/>
                </Relationships>
                """);
            var manifest = new StringBuilder("""
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <bookViews><workbookView/></bookViews>
                  <sheets>
                """);
            var relationships = new StringBuilder("""
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                """);
            for (int i=0;i<sheets.size();i++) {
                Worksheet sheet = sheets.get(i);
                int id = i+1;
                contentTypes.append("<Override PartName=\"/xl/worksheets/").append(sheet.file())
                    .append("\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
                manifest.append("<sheet name=\"").append(escape(sheet.title()).replace("\"","&quot;"))
                    .append("\" sheetId=\"").append(id).append("\" r:id=\"rId").append(id).append("\"/>");
                relationships.append("<Relationship Id=\"rId").append(id)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/")
                    .append(sheet.file()).append("\"/>");
            }
            if (styles != null) {
                contentTypes.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
                relationships.append("<Relationship Id=\"rId").append(sheets.size()+1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
                entry(workbook,"xl/styles.xml",styles);
            }
            entry(workbook,"[Content_Types].xml",contentTypes.append("</Types>").toString());
            entry(workbook,"xl/workbook.xml",manifest.append("</sheets></workbook>").toString());
            entry(workbook,"xl/_rels/workbook.xml.rels",relationships.append("</Relationships>").toString());
            for (Worksheet sheet : sheets) writeSheet(workbook,sheet,arabic,styles != null);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void writeSheet(ZipOutputStream workbook, Worksheet data, boolean arabic, boolean styled) throws IOException {
            var columns = data.columns();
            var sheet = new StringBuilder("""
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                """);
            if (arabic || data.freezeHeader()) {
                sheet.append("<sheetViews><sheetView workbookViewId=\"0\"");
                if (arabic) sheet.append(" rightToLeft=\"1\"");
                sheet.append(">");
                if (data.freezeHeader()) sheet.append("<pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>");
                sheet.append("</sheetView></sheetViews>");
            }
            if (!data.widths().isEmpty()) {
                sheet.append("<cols>");
                for (int col=0;col<data.widths().size();col++) {
                    sheet.append("<col min=\"").append(col+1).append("\" max=\"").append(col+1)
                        .append("\" width=\"").append(data.widths().get(col).width()).append("\" customWidth=\"1\"/>");
                }
                sheet.append("</cols>");
            }
            sheet.append("<sheetData><row r=\"1\"");
            if (styled) sheet.append(" ht=\"22\" customHeight=\"1\"");
            sheet.append(">");
            for (int col=0;col<columns.size();col++) {
                var header = columns.get(col);
                cell(sheet,col,1,arabic?header.titleAr():header.title(),"TEXT",styled?1:0);
            }
            sheet.append("</row>");
            workbook.putNextEntry(new ZipEntry("xl/worksheets/"+data.file()));
            write(workbook,sheet.toString());
            int[] row = {2};
            data.rows().accept(values -> {
                sheet.setLength(0);
                sheet.append("<row r=\"").append(row[0]).append("\">");
                for (int index=0;index<values.size();index++) {
                    String kind = columns.get(index).kind();
                    int style = !styled ? 0 : switch (kind) {
                        case "MONEY" -> 2;
                        case "PERCENT" -> 3;
                        case "DATE" -> 4;
                        default -> 0;
                    };
                    cell(sheet,index,row[0],values.get(index),kind,style);
                }
                sheet.append("</row>");
                write(workbook,sheet.toString());
                row[0]++;
            });
            int firstNote = row[0]+1;
            int noteRow = firstNote;
            for (String note : data.notes()) {
                sheet.setLength(0);
                sheet.append("<row r=\"").append(noteRow).append("\" ht=\"24\" customHeight=\"1\">");
                cell(sheet,0,noteRow,note,"TEXT",0);
                write(workbook,sheet.append("</row>").toString());
                noteRow++;
            }
            write(workbook,"</sheetData>");
            String lastColumn = columnName(columns.size()-1);
            if (data.filter())
                write(workbook,"<autoFilter ref=\"A1:" + lastColumn + (row[0]-1) + "\"/>");
            if (!data.notes().isEmpty()) {
                write(workbook,"<mergeCells count=\"" + data.notes().size() + "\">");
                for (int i=firstNote;i<noteRow;i++) write(workbook,"<mergeCell ref=\"A" + i + ":" + lastColumn + i + "\"/>");
                write(workbook,"</mergeCells>");
            }
            write(workbook,"</worksheet>");
            workbook.closeEntry();
    }

    private static void write(OutputStream stream, String value) {
        try {
            stream.write(value.getBytes(StandardCharsets.UTF_8));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void entry(ZipOutputStream zip, String path, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void cell(StringBuilder xml, int column, int row, String value, String kind, int style) {
        if (value==null) return;
        String reference = columnName(column)+row;
        String number = numericValue(value,kind,style);
        xml.append("<c r=\"").append(reference).append("\"");
        if (style>0 && (number!=null || style==1)) xml.append(" s=\"").append(style).append("\"");
        if (number!=null) {
            xml.append("><v>").append(number).append("</v></c>");
        } else {
            xml.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(escape(value)).append("</t></is></c>");
        }
    }

    private static String numericValue(String value, String kind, int style) {
        try {
            if (kind.equals("NUMBER") || kind.equals("MONEY") || kind.equals("PERCENT")) {
                return new BigDecimal(value).toPlainString();
            }
            if (style==4) {
                var date = LocalDate.parse(value);
                // Excel treats the year 1900 as a leap year.
                long serial = date.toEpochDay()-LocalDate.of(1899,12,31).toEpochDay();
                return serial<=0 ? null : Long.toString(serial+(serial>=60 ? 1 : 0));
            }
        } catch (NumberFormatException | DateTimeParseException ignored) {
            // Import legacy values as literal text.
        }
        return null;
    }

    private static String columnName(int column) {
        var result = new StringBuilder();
        for (int remainder=column+1;remainder>0;remainder=(remainder-1)/26) {
            result.append((char) ('A'+(remainder-1)%26));
        }
        return result.reverse().toString();
    }

    private static String escape(String value) {
        var safe = new StringBuilder(value.length());
        value.codePoints().filter(cp -> cp==9 || cp==10 || cp==13 || cp>=32 && cp<=0xd7ff
            || cp>=0xe000 && cp<=0xfffd || cp>=0x10000 && cp<=0x10ffff).forEach(safe::appendCodePoint);
        return safe.toString().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
    }
}

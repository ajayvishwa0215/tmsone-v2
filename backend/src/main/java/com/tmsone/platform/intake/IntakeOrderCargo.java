package com.tmsone.platform.intake;

import static com.tmsone.platform.intake.DocumentIntakeFields.digits;
import static com.tmsone.platform.intake.DocumentIntakeFields.normalize;

import com.tmsone.platform.intake.DocumentIntakeExtract.TextRow;
import com.tmsone.platform.intake.DocumentIntakeExtract.Word;
import com.tmsone.platform.intake.DocumentIntakeFields.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Reads descriptions and explicit totals from the cargo table of a text PDF. */
final class IntakeOrderCargo {
    private static final float LEFT = Float.NEGATIVE_INFINITY;
    private static final float RIGHT = Float.POSITIVE_INFINITY;
    private static final float PADDING = 2f;
    private static final Pattern CARGO_SECTION = Pattern.compile(
        "^(?:\\d+[.)]\\s*)?cargo (?:specification|details)$");
    private static final Pattern SECTION_BREAK = Pattern.compile("^\\d+[.)]\\s+\\p{L}");
    private static final Pattern DESCRIPTION = Pattern.compile("^description of goods(?: & hs code)?$");
    private static final Pattern GROSS_KG = Pattern.compile("^gross (?:wt|weight)\\s*\\(kg\\)$");
    private static final Pattern NEXT_COLUMN = Pattern.compile("^(?:dimensions?\\b|volume\\b|gross (?:wt|weight)\\b)");
    private static final Pattern HS = Pattern.compile("(?i)\\bHS\\s+Code\\s*:");
    private static final Pattern METADATA = Pattern.compile("(?i)^(?:commercial value|insured|stackable)\\s*:");
    private static final String NUMBER = "(\\d{1,3}(?:,\\d{3}){1,4}|\\d{1,12})(\\.\\d{1,3})?";
    private static final Pattern QUANTITY = Pattern.compile("(?i)^total\\s*:\\s*" + NUMBER
        + "\\s+(units?|pieces?|pcs|pallets?|boxes?|cartons?|containers?|loads?)$");
    private static final Pattern WEIGHT = Pattern.compile("(?i)^" + NUMBER + "\\s*(?:kg)?$");

    private IntakeOrderCargo() { }

    static List<Field> suggestions(List<TextRow> rows) {
        var result = new ArrayList<Field>();
        for (int index = 0; index < rows.size(); index++) {
            TextRow section = rows.get(index);
            if (CARGO_SECTION.matcher(normalize(section.column(LEFT,RIGHT))).matches()) {
                readSection(rows,index,result);
            }
        }
        return result;
    }

    private static void readSection(List<TextRow> rows,int section,List<Field> result) {
        int page = rows.get(section).page();
        for (int index = section + 1; index < rows.size() && index <= section + 5; index++) {
            TextRow row = rows.get(index);
            if (row.page() != page || sectionBreak(row)) return;
            Word description = heading(row,DESCRIPTION);
            Word weight = heading(row,GROSS_KG);
            if (description == null || weight == null || weight.left() <= description.left()) continue;
            float end = descriptionEnd(rows,index,description.left(),weight.left());
            readRows(rows,index,description.left(),end,weight.left(),result);
            return;
        }
    }

    private static Word heading(TextRow row,Pattern title) {
        return row.words().stream().filter(word -> title.matcher(normalize(word.text())).matches())
            .findFirst().orElse(null);
    }

    private static float descriptionEnd(List<TextRow> rows,int header,float start,float end) {
        int page = rows.get(header).page();
        for (TextRow row : rows.subList(header - 1,Math.min(rows.size(),header + 2))) {
            if (row.page() != page) continue;
            for (Word word : row.words()) {
                if (word.left() > start && word.left() < end && NEXT_COLUMN.matcher(normalize(word.text())).find()) {
                    end = word.left();
                }
            }
        }
        return end;
    }

    private static void readRows(List<TextRow> rows,int header,float start,float end,float gross,List<Field> result) {
        int page = rows.get(header).page();
        var descriptions = new ArrayList<String>();
        var item = new StringBuilder();
        boolean codeContinuation = false;
        for (int index = header + 1; index < rows.size(); index++) {
            TextRow row = rows.get(index);
            if (row.page() != page || sectionBreak(row)) break;
            String total = row.column(LEFT,start-PADDING);
            if (normalize(total).startsWith("total:") || normalize(total).startsWith("total :")) {
                addTotals(total,row.column(gross-PADDING,RIGHT),page,result);
                break;
            }
            String cell = row.column(start-PADDING,end-PADDING);
            if (cell.isEmpty() || METADATA.matcher(cell).find()) continue;
            if (codeContinuation) {
                codeContinuation = !cell.contains(")");
                continue;
            }
            var hs = HS.matcher(cell);
            if (hs.find()) {
                append(item,cell.substring(0,hs.start()).strip());
                finishItem(descriptions,item);
                String note = cell.substring(hs.end());
                codeContinuation = note.contains("(") && !note.contains(")");
            } else {
                append(item,cell);
            }
        }
        finishItem(descriptions,item);
        String cargo = String.join(" / ",descriptions);
        if (!cargo.isEmpty() && cargo.length() <= 500) {
            result.add(new Field("cargo",cargo,88,page,"PDF_TEXT",cargo,false));
        }
    }

    private static boolean sectionBreak(TextRow row) {
        return SECTION_BREAK.matcher(normalize(row.column(LEFT,RIGHT))).find();
    }

    private static void append(StringBuilder item,String text) {
        if (text.isEmpty()) return;
        if (!item.isEmpty()) item.append(' ');
        item.append(text);
    }

    private static void finishItem(List<String> descriptions,StringBuilder item) {
        if (item.isEmpty()) return;
        descriptions.add(item.toString());
        item.setLength(0);
    }

    private static void addTotals(String quantity,String kilograms,int page,List<Field> result) {
        var count = QUANTITY.matcher(digits(quantity));
        if (count.matches()) {
            BigDecimal value = amount(count.group(1),count.group(2));
            if (value.signum() > 0 && value.precision()-value.scale() <= 11) {
                result.add(new Field("quantity",value.toPlainString(),92,page,"PDF_TEXT",quantity,false));
                String unit = switch (normalize(count.group(3))) {
                    case "pallet", "pallets" -> "PALLET";
                    case "box", "boxes", "carton", "cartons" -> "BOX";
                    case "container", "containers" -> "CONTAINER";
                    case "load", "loads" -> "LOAD";
                    default -> "PIECE";
                };
                result.add(new Field("unit",unit,88,page,"PDF_TEXT",quantity,false));
            }
        }
        var weight = WEIGHT.matcher(digits(kilograms));
        if (weight.matches()) {
            BigDecimal tonnes = amount(weight.group(1),weight.group(2)).movePointLeft(3).stripTrailingZeros();
            if (tonnes.scale() <= 3 && tonnes.precision()-tonnes.scale() <= 9) {
                result.add(new Field("weight",tonnes.toPlainString(),92,page,"PDF_TEXT",
                    "Gross weight (kg): " + kilograms,false));
            }
        }
    }

    private static BigDecimal amount(String whole,String decimals) {
        return new BigDecimal(whole.replace(",","") + (decimals == null ? "" : decimals)).stripTrailingZeros();
    }
}

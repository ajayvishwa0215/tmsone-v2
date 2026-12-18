package com.tmsone.platform.intake;

import static com.tmsone.platform.intake.DocumentIntakeFields.digits;
import static com.tmsone.platform.intake.DocumentIntakeFields.normalize;

import com.tmsone.platform.intake.DocumentIntakeExtract.TextRow;
import com.tmsone.platform.intake.DocumentIntakeFields.Field;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Suggestions from titled sections and columns on a text PDF. */
final class IntakeOrderLayout {
    private static final float LEFT = Float.NEGATIVE_INFINITY;
    private static final float RIGHT = Float.POSITIVE_INFINITY;
    private static final float PADDING = 2f;
    private static final Pattern NEXT_SECTION = Pattern.compile(
        "^(?:\\d+[.)]\\s*)?(?:schedule\\b|cargo (?:specification|details)\\b|special instructions\\b)");
    private static final Pattern REFERENCE = Pattern.compile("(?i)^order (?:number|no\\.?)\\s*:\\s*([^\\s:]{1,120})$");
    private static final Pattern TAX = Pattern.compile("(?i)^(?:trn|vat (?:no\\.?|number)|tax registration)\\s*:\\s*([0-9-]{5,40})$");
    private static final Pattern EMAIL = Pattern.compile("(?i)^e-?mail\\s*:\\s*([^\\s@]+@[^\\s@]+\\.[^\\s@]+)$");
    private static final Pattern PHONE = Pattern.compile(
        "(?i)^(?:phone\\s*:|tel\\.?\\s*:|contact\\s*:[^|]*\\|)\\s*(\\+?[0-9][0-9 ()-]{5,24})$");
    private static final Pattern METADATA = Pattern.compile("^[^:]{1,40}:\\s*.*$");
    private static final Pattern VEHICLE_TYPE = Pattern.compile("(?i)^vehicle type\\s*:\\s*(.+)$");
    private static final Pattern BOX_TRUCK = Pattern.compile("\\bbox truck\\b");
    private static final Pattern INSTRUCTIONS = Pattern.compile(
        "^(?:\\d+[.)]\\s*)?special instructions(?:\\s*(?:&|and) required documents)?$");
    private static final Pattern SECTION_TITLE = Pattern.compile("^\\d+[.)]\\s+[^:]+$");
    private static final Set<String> HEADING_STARTS = Set.of("ordering","bill","assigned","carrier","shipper","loading","consignee","delivery");

    private IntakeOrderLayout() { }

    private enum Party {
        CUSTOMER("ordering party(?: \\(principal\\))?|ordering customer|bill to", "customerName", "customerAddress"),
        CARRIER("assigned carrier(?: / haulier)?|assigned haulier|carrier / haulier", null, null),
        PICKUP("shipper(?: / loading location)?|loading location", "pickup", "pickupAddress"),
        DELIVERY("consignee(?: / delivery location)?|delivery location", "delivery", "deliveryAddress");

        private final Pattern heading;
        private final String nameKey;
        private final String addressKey;

        Party(String heading,String nameKey,String addressKey) {
            this.heading = Pattern.compile("^(?:" + heading + ")");
            this.nameKey = nameKey;
            this.addressKey = addressKey;
        }
    }

    private record Heading(Party party,float start) { }

    static List<Field> suggestions(List<TextRow> rows,ZoneId branchZone,String branchCurrency) {
        var found = new ArrayList<Field>();
        for (int index=0; index<rows.size(); index++) {
            TextRow row = rows.get(index);
            if (row.page() == 1 && index < 12) reference(row,found);
            if (INSTRUCTIONS.matcher(normalize(row.column(LEFT,RIGHT))).matches()) instructions(rows,index,found);
            var headings = headings(row);
            for (int column=0; column<headings.size(); column++) {
                Heading heading = headings.get(column);
                float end = column+1 == headings.size() ? RIGHT : headings.get(column+1).start()-PADDING;
                partyDetails(rows,index,heading,end,found);
            }
        }
        found.addAll(IntakeOrderSchedule.suggestions(rows,branchZone,branchCurrency));
        found.addAll(IntakeOrderCargo.suggestions(rows));
        return List.copyOf(found);
    }

    private static void reference(TextRow row,List<Field> found) {
        for (var word : row.words()) {
            if (!"order".equals(firstWord(word.text()))) continue;
            String text = row.column(word.left(),RIGHT);
            var source = REFERENCE.matcher(text);
            if (source.matches()) {
                add(found,"reference",source.group(1),row.page(),text);
                return;
            }
        }
    }

    private static List<Heading> headings(TextRow row) {
        var possible = new ArrayList<Heading>();
        for (int index=0; index<row.words().size(); index++) {
            var word = row.words().get(index);
            String first = firstWord(word.text());
            if (!HEADING_STARTS.contains(first)) continue;
            String tail = normalize(row.column(word.left(),RIGHT));
            for (Party party : Party.values()) {
                var match = party.heading.matcher(tail);
                if (match.lookingAt()) {
                    possible.add(new Heading(party,word.left()));
                    int remaining = match.end()-normalize(word.text()).length()-1;
                    while (remaining > 0 && index+1<row.words().size()) {
                        remaining -= normalize(row.words().get(++index).text()).length()+1;
                    }
                    break;
                }
            }
        }
        var headings = new ArrayList<Heading>();
        for (int i=0; i<possible.size(); i++) {
            var item = possible.get(i);
            float end = i+1 == possible.size() ? RIGHT : possible.get(i+1).start()-PADDING;
            if (item.party().heading.matcher(normalize(row.column(item.start(),end))).matches()) headings.add(item);
        }
        return headings;
    }

    private static String firstWord(String text) {
        String normalized = normalize(text);
        int space = normalized.indexOf(' ');
        return space < 0 ? normalized : normalized.substring(0,space);
    }

    private static void partyDetails(List<TextRow> rows,int header,Heading heading,float end,List<Field> found) {
        var content = new ArrayList<String>();
        int page = rows.get(header).page();
        for (int i=header+1; i<rows.size() && i<=header+9; i++) {
            var row = rows.get(i);
            if (row.page() != page || NEXT_SECTION.matcher(normalize(row.column(LEFT,RIGHT))).find() || !headings(row).isEmpty()) break;
            String text = row.column(heading.start()-PADDING,end);
            if (!text.isEmpty()) content.add(text);
        }
        Party party = heading.party();
        if (party == Party.CARRIER) {
            for (String line : content) {
                var vehicle = VEHICLE_TYPE.matcher(line);
                if (vehicle.matches() && BOX_TRUCK.matcher(normalize(vehicle.group(1))).find()) {
                    add(found,"equipment","BOX_TRUCK",page,line);
                }
            }
            return;
        }
        if (content.isEmpty() || METADATA.matcher(content.getFirst()).matches()) return;

        String name = content.getFirst();
        if (name.length() <= 180) add(found,party.nameKey,name,page,name);
        var address = new ArrayList<String>();
        for (String line : content.subList(1,content.size())) {
            if (METADATA.matcher(line).matches() || address.size() == 3) break;
            address.add(line);
        }
        if (!address.isEmpty()) {
            String text = String.join(" ",address);
            if (text.length() <= 500) add(found,party.addressKey,text,page,text);
        }
        if (party != Party.CUSTOMER) return;
        for (String line : content.subList(1,content.size())) {
            matchingValue(found,"customerTaxRegistration",TAX,digits(line),page,line);
            matchingValue(found,"customerEmail",EMAIL,line,page,line);
            matchingValue(found,"customerPhone",PHONE,digits(line),page,line);
        }
    }

    private static void instructions(List<TextRow> rows,int heading,List<Field> found) {
        int page = rows.get(heading).page();
        var notes = new ArrayList<String>();
        for (int index=heading+1; index<rows.size() && index<=heading+16; index++) {
            var row = rows.get(index);
            String line = row.column(LEFT,RIGHT);
            if (row.page() != page || SECTION_TITLE.matcher(line).matches() || !headings(row).isEmpty()) break;
            if (!line.isBlank() && !normalize(line).equals("operational & compliance notes:")) notes.add(line);
        }
        String text = String.join("\n",notes);
        if (!text.isEmpty() && text.length() <= 2000) {
            found.add(new Field("instructions",text,88,page,"PDF_TEXT",text,false));
        }
    }

    private static void matchingValue(List<Field> fields,String key,Pattern pattern,String text,int page,String evidence) {
        var match = pattern.matcher(text);
        if (match.matches()) add(fields,key,match.group(1),page,evidence);
    }

    private static void add(List<Field> fields,String key,String value,int page,String evidence) {
        if (value.length() <= 500) fields.add(new Field(key,value,88,page,"PDF_TEXT",evidence,false));
    }
}

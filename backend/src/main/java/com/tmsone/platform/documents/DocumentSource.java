package com.tmsone.platform.documents;

import com.tmsone.platform.iam.CurrentUser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public interface DocumentSource {
    Set<DocumentType> types();

    List<Field> fields(DocumentType type);

    default List<TmsOnePdf.BodySection> bodySections(DocumentType type) { return List.of(); }

    List<RecordChoice> records(CurrentUser user, UUID tenant, UUID branch, DocumentType type, String search);

    PrintRecord read(CurrentUser user, UUID tenant, UUID branch, DocumentType type, UUID id, boolean arabic);

    record Field(String key, String en, String ar, String type) { }

    record RecordChoice(UUID id, String reference, String description) { }

    record PrintRecord(TmsOnePdf.Document document, Map<String,Object> values, UUID customerId, String filename) { }

    static List<Field> catalog(TmsOnePdf.Document document, Map<String,String> types, Field... extra) {
        var fields = new LinkedHashMap<String,Field>();
        fields.put("reference", new Field("reference", "Document reference", "مرجع المستند", "TEXT"));
        for (var field : document.fields()) {
            if (!field.key().equals("reference")) {
                fields.put(field.key(), new Field(field.key(), field.english(), field.arabic(), types.getOrDefault(field.key(), "TEXT")));
            }
        }
        for (var field : extra) fields.put(field.key(), field);
        return List.copyOf(fields.values());
    }

    static List<RecordChoice> choices(List<Map<String,Object>> rows) {
        return rows.stream().map(row -> new RecordChoice((UUID) row.get("id"), (String) row.get("reference"),
            (String) row.get("description"))).toList();
    }

    static String searchTerm(String query) {
        return query == null ? "" : query.strip();
    }
}

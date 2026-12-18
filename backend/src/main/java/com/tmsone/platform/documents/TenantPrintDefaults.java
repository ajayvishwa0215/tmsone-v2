package com.tmsone.platform.documents;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
class TenantPrintDefaults {
    private final NamedParameterJdbcTemplate db;
    private final ObjectMapper json;

    TenantPrintDefaults(NamedParameterJdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    Settings settings(UUID tenant) {
        return db.query("""
            SELECT document_type,template_id,snapshot_name FROM tenant_print_defaults WHERE tenant_id=:tenant
            """, tenant(tenant), rs -> {
                var selections = new EnumMap<DocumentType,UUID>(DocumentType.class);
                var names = new EnumMap<DocumentType,String>(DocumentType.class);
                while (rs.next()) {
                    var type = DocumentType.valueOf(rs.getString("document_type"));
                    selections.put(type,rs.getObject("template_id",UUID.class));
                    String name = rs.getString("snapshot_name");
                    if (name != null) names.put(type,name);
                }
                return new Settings(selections,names);
            });
    }

    Selection find(UUID tenant, DocumentType type) {
        return db.query("""
            SELECT template_id,selection_id,snapshot_name,snapshot_layout::text AS layout
            FROM tenant_print_defaults WHERE (tenant_id,document_type)=(:tenant,:type)
            """, tenant(tenant).addValue("type",type.name()), rs -> {
                if (!rs.next()) return null;
                String layout = rs.getString("layout");
                return new Selection(rs.getObject("template_id", UUID.class),rs.getObject("selection_id", UUID.class),
                    rs.getString("snapshot_name"),layout == null ? null : json.readValue(layout,DocumentLayout.class));
            });
    }

    void set(UUID tenant, DocumentType type, UUID templateId, String name, DocumentLayout layout) {
        db.update("""
            INSERT INTO tenant_print_defaults(tenant_id,document_type,template_id,snapshot_name,snapshot_layout)
            VALUES (:tenant,:type,:template,:name,cast(:layout as jsonb))
            ON CONFLICT (tenant_id,document_type) DO UPDATE SET
                template_id=excluded.template_id,selection_id=excluded.selection_id,
                snapshot_name=excluded.snapshot_name,snapshot_layout=excluded.snapshot_layout
            """, tenant(tenant).addValue("type",type.name()).addValue("template",templateId)
                .addValue("name",name).addValue("layout",layout == null ? null : json.writeValueAsString(layout)));
    }

    void clear(UUID tenant, DocumentType type) {
        db.update("""
            DELETE FROM tenant_print_defaults WHERE (tenant_id,document_type)=(:tenant,:type)
            """, tenant(tenant).addValue("type",type.name()));
    }

    void clearForTemplate(UUID tenant, UUID templateId) {
        db.update("""
            DELETE FROM tenant_print_defaults WHERE tenant_id=:tenant AND template_id=:template
            """, tenant(tenant).addValue("template",templateId));
    }

    private static MapSqlParameterSource tenant(UUID tenant) {
        return new MapSqlParameterSource("tenant",tenant);
    }

    record Selection(UUID sourceId, UUID selectionId, String snapshotName, DocumentLayout snapshot) { }
    record Settings(Map<DocumentType,UUID> selections, Map<DocumentType,String> names) { }
}

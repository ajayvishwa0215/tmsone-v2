package com.tmsone.platform.digital;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/branches/{branch}/search")
class WorkspaceDocumentSearch {
    private static final int LIMIT = 18;
    private static final String TRANSPORT = """
        SELECT 'ORDER' AS type,o.id,o.reference AS title,c.name AS subtitle,o.customer_reference AS alternate,
               o.status,NULL::text AS kind,o.updated_at AS changed_at
        FROM transport_orders o JOIN transport_customers c
          ON (c.tenant_id,c.branch_id,c.id)=(o.tenant_id,o.branch_id,o.customer_id)
        WHERE o.tenant_id=:tenant AND o.branch_id=:branch
        UNION ALL
        SELECT 'TRIP',t.id,t.reference,l.reference,NULL,t.status,NULL,t.updated_at
        FROM transport_trips t LEFT JOIN transport_loads l
          ON (l.tenant_id,l.branch_id,l.id)=(t.tenant_id,t.branch_id,t.load_id)
        WHERE t.tenant_id=:tenant AND t.branch_id=:branch
        UNION ALL
        SELECT 'LOAD',l.id,l.reference,l.name,NULL,l.status,NULL,l.created_at
        FROM transport_loads l WHERE l.tenant_id=:tenant AND l.branch_id=:branch
        """;
    private static final String BILLING = """
        SELECT 'INVOICE' AS type,i.id,i.reference AS title,i.customer_name AS subtitle,i.purchase_reference AS alternate,
               i.status,i.document_type AS kind,i.created_at AS changed_at
        FROM commercial_invoices i WHERE i.tenant_id=:tenant AND i.branch_id=:branch
        UNION ALL
        SELECT 'PROFORMA',p.id,p.reference,p.customer_name,NULL,p.status,NULL,p.created_at
        FROM commercial_proformas p WHERE p.tenant_id=:tenant AND p.branch_id=:branch
        """;
    private static final String INTAKE = """
        SELECT 'INTAKE' AS type,d.id,d.filename AS title,d.result_reference AS subtitle,NULL::text AS alternate,
               d.status,d.kind,d.updated_at AS changed_at
        FROM document_intake d WHERE d.tenant_id=:tenant AND d.branch_id=:branch
          AND (CASE WHEN d.kind='CARRIER_INVOICE' THEN :finance ELSE :transport END)
        """;
    private static final String RANK_BY_TITLE = """
        CASE WHEN lower(title)=:term THEN 0
             WHEN strpos(lower(title),:term)=1 THEN 1
             WHEN strpos(lower(title),:term)>0 THEN 2
             ELSE 3 END
        """;
    private static final Comparator<Match> RANKING = Comparator.comparingInt(Match::rank)
        .thenComparing(Match::changedAt, Comparator.nullsLast(Comparator.reverseOrder()))
        .thenComparing(match -> match.item().id());

    private final TenantAccess access;
    private final DigitalAccess digital;
    private final DigitalDocuments documents;
    private final TenantFeatureFlags features;
    private final NamedParameterJdbcTemplate db;

    WorkspaceDocumentSearch(TenantAccess access, DigitalAccess digital, DigitalDocuments documents,
                            TenantFeatureFlags features, NamedParameterJdbcTemplate db) {
        this.access=access;
        this.digital=digital;
        this.documents=documents;
        this.features=features;
        this.db=db;
    }

    @GetMapping("/documents")
    @Transactional(readOnly=true, timeout=5)
    public ResponseEntity<Results> search(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenant,
            @PathVariable UUID branch,@RequestParam(defaultValue="") @Size(max=120) String q) {
        access.requireBranchAccess(user,tenant,branch);
        String term = q.strip().toLowerCase(Locale.ROOT);
        if (term.codePointCount(0,term.length())<2) return response(List.of());

        var permissions = access.grantsFor(user,tenant).permissionKeys();
        boolean transport = permissions.contains("transport.view");
        boolean finance = permissions.contains("finance.view");
        var actor = permissions.contains("digital.view") ? digital.actor(user,tenant,branch) : null;
        var matches = new ArrayList<Match>();
        var sources = new ArrayList<String>();
        if (transport) sources.add(TRANSPORT);
        if (finance) sources.add(BILLING);
        if (actor != null && actor.internal() && (transport || finance) && features.enabled(tenant,Feature.DOCUMENT_INTAKE)) {
            sources.add(INTAKE);
        }
        if (!sources.isEmpty()) {
            var parameters = new MapSqlParameterSource("tenant",tenant).addValue("branch",branch).addValue("term",term)
                .addValue("limit",LIMIT).addValue("transport",transport).addValue("finance",finance);
            matches.addAll(db.query("SELECT *, " + RANK_BY_TITLE + " AS rank FROM (" + String.join(" UNION ALL ",sources) + """
                ) records WHERE strpos(lower(title),:term)>0 OR strpos(lower(subtitle),:term)>0 OR strpos(lower(alternate),:term)>0
                ORDER BY rank,changed_at DESC NULLS LAST,id LIMIT :limit
                """,parameters,(rs,row) -> new Match(
                    new Item(rs.getString("type"),rs.getObject("id",UUID.class),rs.getString("title"),
                        rs.getString("subtitle"),rs.getString("status"),rs.getString("kind"),null),
                    rs.getInt("rank"),rs.getObject("changed_at",OffsetDateTime.class))));
        }
        if (actor != null) {
            var visibility = DigitalDocuments.Visibility.forPermissions(actor,permissions);
            for (var entry : documents.searchWorkspace(visibility,term,LIMIT)) {
                String filename = entry.title().equals(entry.filename()) ? null : entry.filename();
                var item = new Item("DOCUMENT",entry.id(),entry.title(),filename,entry.status(),entry.kind(),entry.source().name());
                matches.add(new Match(item,titleRank(entry.title(),term),entry.changedAt()));
            }
        }
        return response(matches.stream().sorted(RANKING).limit(LIMIT).map(Match::item).toList());
    }

    private static int titleRank(String title,String term) {
        String normalized = title.toLowerCase(Locale.ROOT);
        if (normalized.equals(term)) return 0;
        if (normalized.startsWith(term)) return 1;
        return normalized.contains(term) ? 2 : 3;
    }

    private static ResponseEntity<Results> response(List<Item> items) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Results(items));
    }

    record Item(String type,UUID id,String title,String subtitle,String status,String kind,String source) { }
    record Results(List<Item> items) { }
    private record Match(Item item,int rank,OffsetDateTime changedAt) { }
}

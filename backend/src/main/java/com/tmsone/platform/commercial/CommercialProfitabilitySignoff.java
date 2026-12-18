package com.tmsone.platform.commercial;

import com.tmsone.platform.commercial.CommercialPerformanceController.Period;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CommercialProfitabilitySignoff {
    private final NamedParameterJdbcTemplate db;

    CommercialProfitabilitySignoff(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    List<SignedPeriod> overlapping(Period period) {
        return db.query("""
            SELECT id,start_on,end_on,currency,signed_by_name,signed_at,note
            FROM commercial_profitability_periods
            WHERE tenant_id=:tenant AND branch_id=:branch AND currency=:currency AND start_on<=:to AND end_on>=:from
            ORDER BY start_on,end_on
            """,period.parameters(), (rs,row) -> new SignedPeriod(rs.getObject("id",UUID.class),
                rs.getObject("start_on",LocalDate.class),rs.getObject("end_on",LocalDate.class),
                rs.getString("currency").strip(),rs.getString("signed_by_name"),rs.getObject("signed_at",OffsetDateTime.class),rs.getString("note")));
    }

    List<RuleSnapshot> policy(Period period, UUID snapshot) {
        var result = db.query("""
            SELECT j.category,j.mode,j.trip_share,j.unlinked_basis,j.updated_at
            FROM commercial_profitability_periods p
            CROSS JOIN LATERAL jsonb_to_recordset(p.allocation_policy)
                AS j(category text,mode text,trip_share numeric,unlinked_basis text,updated_at timestamptz,sequence int)
            WHERE p.tenant_id=:tenant AND p.branch_id=:branch AND p.id=:snapshot ORDER BY j.sequence
            """, period.parameters().addValue("snapshot",snapshot), (rs,row) -> new RuleSnapshot(rs.getString("category"),
                rs.getString("mode"),rs.getBigDecimal("trip_share"),rs.getString("unlinked_basis"),rs.getObject("updated_at",OffsetDateTime.class)));
        if (result.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Signed allocation policy was not found");
        return result;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public SignedPeriod sign(Period period, UUID actor, String note) {
        if (period.to().isAfter(period.businessDate())) throw CommercialBillingStore.invalid("Choose a report period ending today or earlier");
        if (!overlapping(period).isEmpty()) throw overlap();
        var params = period.parameters().addValue("actor",actor).addValue("note",CommercialBillingStore.clean(note));
        UUID snapshot = db.queryForObject("""
            INSERT INTO commercial_profitability_periods
                (tenant_id,branch_id,start_on,end_on,currency,allocation_policy,signed_by,signed_by_name,note)
            SELECT :tenant,:branch,:from,:to,:currency,
                (SELECT jsonb_agg(jsonb_build_object('category',c.category,'mode',coalesce(r.mode,c.default_mode),
                    'trip_share',coalesce(r.trip_share,c.default_trip_share),'unlinked_basis',coalesce(r.unlinked_basis,'NONE'),
                    'updated_at',r.updated_at,'sequence',c.sequence) ORDER BY c.sequence)
                 FROM commercial_cost_categories c LEFT JOIN commercial_cost_rules r
                    ON (r.tenant_id,r.branch_id,r.category)=(:tenant,:branch,c.category)),u.id,u.display_name,:note
            FROM app_users u WHERE u.id=:actor RETURNING id
            """,params,UUID.class);
        params.addValue("snapshot",snapshot);
        try {
            db.update("""
                INSERT INTO commercial_profitability_days(tenant_id,branch_id,signed_on,period_id)
                SELECT :tenant,:branch,cast(:from as date)+n,:snapshot
                FROM generate_series(0,cast(:to as date)-cast(:from as date)) n ORDER BY n
                """,params);
        } catch (DuplicateKeyException duplicate) {
            throw overlap();
        }
        for (var dimension : CommercialProfitability.Dimension.values()) {
            params.addValue("dimension",dimension.name());
            db.update(CommercialProfitability.liveSource(dimension) + """
                INSERT INTO commercial_profitability_entries(tenant_id,branch_id,period_id,dimension,group_key,group_label,
                    job_id,trip_id,job_reference,order_id,order_reference,invoice_id,customer_name,lane,contract_code,
                    service_on,expected,revenue,estimated,actual)
                SELECT :tenant,:branch,:snapshot,:dimension,e.* FROM live_entries e
                """,params);
        }
        db.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES(:tenant,:actor,'commercial.profitability.signed','commercial_profitability_period',
                cast(:snapshot as text),jsonb_build_object('branchId',cast(:branch as uuid),'from',cast(:from as date),'to',cast(:to as date)))
            """,params);
        return overlapping(period).stream().filter(entry -> entry.id().equals(snapshot)).findFirst().orElseThrow();
    }

    private static ResponseStatusException overlap() {
        return CommercialBillingStore.conflict("Choose dates that do not overlap a signed profitability period");
    }

    record SignedPeriod(UUID id, LocalDate from, LocalDate to, String currency, String signedBy,
                        OffsetDateTime signedAt, String note) { }
    record RuleSnapshot(String category, String mode, BigDecimal tripShare, String unlinkedBasis, OffsetDateTime updatedAt) { }
}

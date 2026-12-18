package com.tmsone.platform.settings;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class NumberSeries {
    private static final String SERIES_SELECT = """
        SELECT c.code,c.name,c.name_ar,
            coalesce(s.prefix,c.prefix) AS prefix,coalesce(s.padding,c.padding) AS padding,
            coalesce(s.next_value,c.start_value) AS next_value,coalesce(s.revision,0) AS revision,
            tmsone_number_series_preview(t.id,coalesce(s.prefix,c.prefix),coalesce(s.padding,c.padding),
                coalesce(s.next_value,c.start_value)) AS preview
        FROM tenants t CROSS JOIN number_series_catalog c
        LEFT JOIN tenant_number_series s ON (s.tenant_id,s.series_code)=(t.id,c.code)
        WHERE t.id=?
        """;
    private static final RowMapper<Series> SERIES_ROW = (rs, row) -> new Series(
        rs.getString("code"), rs.getString("name"), rs.getString("name_ar"), rs.getString("prefix"),
        rs.getInt("padding"), rs.getLong("next_value"), rs.getString("preview"), rs.getLong("revision"));

    private final JdbcTemplate jdbc;

    NumberSeries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<Series> list(UUID tenant) {
        scope(tenant);
        return jdbc.query(SERIES_SELECT + " ORDER BY c.display_order", SERIES_ROW, tenant);
    }

    @Transactional
    public Series save(UUID tenant, UUID actor, String code, Update input) {
        scope(tenant);
        jdbc.query("SELECT tmsone_initialize_number_series(?,?)", rs -> null, tenant, code);
        boolean found = !jdbc.queryForList("""
            SELECT true FROM tenant_number_series WHERE tenant_id=? AND series_code=? FOR UPDATE
            """, Boolean.class, tenant, code).isEmpty();
        if (!found) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Number series not found");
        var previous = current(tenant, code);
        if (previous.revision() != input.revision()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The number series has changed. Reload it before saving.");
        }
        if (input.nextValue() < previous.nextValue()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The next number can only move forward");
        }
        String prefix = input.prefix().toUpperCase(Locale.ROOT);
        if (prefix.equals(previous.prefix()) && input.padding() == previous.padding() && input.nextValue() == previous.nextValue()) {
            return previous;
        }
        jdbc.update("""
            UPDATE tenant_number_series SET prefix=?,padding=?,next_value=?,revision=revision+1
            WHERE tenant_id=? AND series_code=?
            """, prefix, input.padding(), input.nextValue(), tenant, code);
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'settings.number_series.updated','number_series',?,jsonb_build_object(
                'before',jsonb_build_object('prefix',CAST(? AS text),'padding',CAST(? AS integer),'nextValue',CAST(? AS bigint)),
                'after',jsonb_build_object('prefix',CAST(? AS text),'padding',CAST(? AS integer),'nextValue',CAST(? AS bigint))))
            """, tenant, actor, code, previous.prefix(), previous.padding(), previous.nextValue(),
            prefix, input.padding(), input.nextValue());
        return current(tenant, code);
    }

    private Series current(UUID tenant, String code) {
        return jdbc.queryForObject(SERIES_SELECT + " AND c.code=?", SERIES_ROW, tenant, code);
    }

    private void scope(UUID tenant) {
        jdbc.queryForObject("SELECT set_config('tmsone.tenant_id',?,true)", String.class, tenant.toString());
    }

    record Series(String code, String name, String nameAr, String prefix, int padding, long nextValue, String preview, long revision) { }

    record Update(
        @NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9-]{0,14}") String prefix,
        @NotNull @Min(1) @Max(12) Integer padding,
        @NotNull @Min(1) @Max(999999999999L) Long nextValue,
        @NotNull @Min(0) Long revision
    ) { }
}

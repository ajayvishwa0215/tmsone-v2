package com.tmsone.platform.settings;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Currency;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OperatingSettings {
    private final JdbcTemplate jdbc;

    OperatingSettings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Organization organization(UUID tenant) {
        return jdbc.queryForObject("""
            SELECT t.name,t.name_ar,t.country_code,t.currency,t.tax_rate,t.date_format,t.timezone,t.default_locale,p.tax_registration,p.registered_address,
                coalesce(p.fiscal_start_month,1) AS fiscal_start_month,coalesce(p.lease_cost_basis,'MONTHLY') AS lease_cost_basis
            FROM tenants t LEFT JOIN tenant_operating_profiles p ON p.tenant_id=t.id WHERE t.id=?
            """, (rs,n) -> new Organization(rs.getString("name"),rs.getString("name_ar"),rs.getString("country_code").strip(),
                rs.getString("currency").strip(),rs.getBigDecimal("tax_rate"),rs.getString("date_format"),rs.getString("timezone"),rs.getString("default_locale"),
                rs.getString("tax_registration"),rs.getString("registered_address"),
                rs.getInt("fiscal_start_month"),rs.getString("lease_cost_basis")),tenant);
    }

    public Defaults defaults(UUID tenant, UUID branch) {
        return jdbc.queryForObject("""
            SELECT coalesce(s.default_service,'STANDARD'),coalesce(s.default_purpose,'CUSTOMER_DELIVERY'),
                coalesce(s.default_ownership,'OWNED'),coalesce(s.default_driver_pay,'PER_TRIP'),coalesce(s.default_rate_basis,'PER_TRIP'),
                coalesce(s.fuel_surcharge,0),coalesce(s.payment_terms_days,30),coalesce(s.independent_approver,false),
                coalesce(s.approval_threshold,0),coalesce(s.settlement_cycle,'PER_TRIP_CLOSE'),b.date_format,b.tax_rate_override
            FROM branches b LEFT JOIN branch_operating_settings s ON (s.tenant_id,s.branch_id)=(b.tenant_id,b.id)
            WHERE b.tenant_id=? AND b.id=?
            """, (rs,n) -> new Defaults(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),
                rs.getBigDecimal(6),rs.getInt(7),rs.getBoolean(8),rs.getBigDecimal(9),rs.getString(10),rs.getString(11),rs.getBigDecimal(12)),tenant,branch);
    }

    public BillingIdentity billingIdentity(UUID tenant) {
        return jdbc.query("SELECT tax_registration,registered_address FROM tenant_operating_profiles WHERE tenant_id=?",
            rs -> rs.next() ? new BillingIdentity(rs.getString(1),rs.getString(2)) : new BillingIdentity(null,null),tenant);
    }

    public void validateApproval(UUID tenant, UUID branch, UUID creator, UUID reviewer, BigDecimal amount) {
        if (!reviewer.equals(creator)) return;
        Defaults policy = defaults(tenant,branch);
        if (policy.independentApprover() && amount.compareTo(policy.approvalThreshold()) >= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This document requires approval by a different user");
        }
    }

    public static LocalDate settlementDueOn(LocalDate serviceOn, String cycle) {
        return switch (cycle) {
            case "MONTHLY" -> serviceOn.with(TemporalAdjusters.lastDayOfMonth());
            case "WEEKLY" -> serviceOn.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            case "BIWEEKLY" -> {
                LocalDate sunday = serviceOn.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
                long week = ChronoUnit.WEEKS.between(LocalDate.of(1970,1,11),sunday);
                yield Math.floorMod(week,2) == 0 ? sunday : sunday.plusWeeks(1);
            }
            default -> serviceOn;
        };
    }

    @Transactional
    public Organization saveOrganization(UUID tenant, UUID actor, Organization input) {
        try {
            ZoneId.of(input.timezone());
            Currency.getInstance(input.currency());
        } catch (IllegalArgumentException | DateTimeException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid currency and time zone");
        }
        String before = jdbc.queryForObject("SELECT currency FROM tenants WHERE id=? FOR UPDATE",String.class,tenant);
        if (!input.currency().equals(before.strip())) {
            jdbc.queryForList("SELECT id FROM branches WHERE tenant_id=? ORDER BY id FOR UPDATE",UUID.class,tenant);
            boolean activity = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT tmsone_has_operational_activity(?)", Boolean.class, tenant));
            if (activity) throw new ResponseStatusException(HttpStatus.CONFLICT,"The workspace currency is locked once operational records exist");
        }
        jdbc.update("""
            UPDATE tenants SET name=?,name_ar=?,country_code=?,currency=?,tax_rate=?,date_format=coalesce(?,date_format),timezone=?,default_locale=?,updated_at=now()
            WHERE id=?
            """,input.name().strip(),clean(input.nameAr()),input.countryCode(),input.currency(),input.taxRate(),input.dateFormat(),input.timezone(),input.defaultLocale(),tenant);
        // Older clients omit the address. An explicit blank value clears it.
        jdbc.update("""
            INSERT INTO tenant_operating_profiles(tenant_id,tax_registration,registered_address,fiscal_start_month,lease_cost_basis,updated_by)
            VALUES (?,?,?,?,?,?)
            ON CONFLICT (tenant_id) DO UPDATE SET tax_registration=EXCLUDED.tax_registration,
                registered_address=CASE WHEN ? THEN EXCLUDED.registered_address ELSE tenant_operating_profiles.registered_address END,
                fiscal_start_month=EXCLUDED.fiscal_start_month,lease_cost_basis=EXCLUDED.lease_cost_basis,
                updated_by=EXCLUDED.updated_by,updated_at=now()
            """,tenant,clean(input.taxRegistration()),clean(input.registeredAddress()),input.fiscalStartMonth(),
            input.leaseCostBasis(),actor,input.registeredAddress()!=null);
        audit(tenant,null,actor,"operating.organization.updated",tenant);
        return organization(tenant);
    }

    @Transactional
    public Defaults saveDefaults(UUID tenant, UUID branch, UUID actor, Defaults input, boolean canChangeTax) {
        // Legacy clients omit the regional fields. A null rate on the new form restores inheritance.
        if (input.dateFormat() != null) {
            jdbc.update("UPDATE branches SET date_format=?, tax_rate_override=CASE WHEN ? THEN ? ELSE tax_rate_override END WHERE tenant_id=? AND id=?",
                input.dateFormat(),canChangeTax,input.taxRateOverride(),tenant,branch);
        }
        String cycle = input.settlementCycle() == null ? defaults(tenant,branch).settlementCycle() : input.settlementCycle();
        jdbc.update("""
            INSERT INTO branch_operating_settings(tenant_id,branch_id,default_service,default_purpose,default_ownership,
                 default_driver_pay,default_rate_basis,fuel_surcharge,payment_terms_days,independent_approver,approval_threshold,settlement_cycle,updated_by)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (tenant_id,branch_id) DO UPDATE SET default_service=EXCLUDED.default_service,
                 default_purpose=EXCLUDED.default_purpose,default_ownership=EXCLUDED.default_ownership,
                 default_driver_pay=EXCLUDED.default_driver_pay,default_rate_basis=EXCLUDED.default_rate_basis,
                 fuel_surcharge=EXCLUDED.fuel_surcharge,payment_terms_days=EXCLUDED.payment_terms_days,
                 independent_approver=EXCLUDED.independent_approver,approval_threshold=EXCLUDED.approval_threshold,
                 settlement_cycle=EXCLUDED.settlement_cycle,
                 updated_by=EXCLUDED.updated_by,updated_at=now()
            """,tenant,branch,input.defaultService(),input.defaultPurpose(),input.defaultOwnership(),input.defaultDriverPay(),
            input.defaultRateBasis(),input.fuelSurcharge(),input.paymentTermsDays(),input.independentApprover(),input.approvalThreshold(),cycle,actor);
        audit(tenant,branch,actor,"operating.branch.updated",branch);
        return defaults(tenant,branch);
    }

    private void audit(UUID tenant, UUID branch, UUID actor, String event, UUID entity) {
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,?,'operating_settings',?,jsonb_strip_nulls(jsonb_build_object('branchId',?::text)))
            """,tenant,actor,event,entity.toString(),branch);
    }

    private static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    public record BillingIdentity(String taxRegistration, String registeredAddress) { }
    record Organization(@NotBlank @Size(max=180) String name,@Size(max=180) String nameAr,
        @NotBlank @Pattern(regexp="AE|SA|OM|BH|QA|KW|MA|IN|KE") String countryCode,
        @NotBlank @Pattern(regexp="[A-Z]{3}") String currency,
        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=4) BigDecimal taxRate,
        @Pattern(regexp="AUTO|DMY|MDY|ISO") String dateFormat,
        @NotBlank @Size(max=80) String timezone,@NotBlank @Pattern(regexp="en|ar|fr") String defaultLocale,
        @Size(max=40) @Pattern(regexp="[A-Za-z0-9 -]*") String taxRegistration,
        @Size(max=500) String registeredAddress,
        @Min(1) @Max(12) int fiscalStartMonth,@NotBlank @Pattern(regexp="MONTHLY|PER_KM|FIXED") String leaseCostBasis) { }
    public record Defaults(
        @NotBlank @Pattern(regexp="STANDARD|EXPRESS|DEDICATED|MULTI_DROP|RETURN_LOAD|INTER_BRANCH|FULL_TRUCKLOAD|PART_LOAD|PRIMARY|SECONDARY|LAST_MILE") String defaultService,
        @NotBlank @Pattern(regexp="CUSTOMER_DELIVERY|PICKUP_DELIVERY|RETURN_BACKHAUL|INTER_BRANCH") String defaultPurpose,
        @NotBlank @Pattern(regexp="OWNED|LEASED|SUBCONTRACTED") String defaultOwnership,
        @NotBlank @Pattern(regexp="SALARY|PER_TRIP|PER_DAY|PER_KM|HOURLY") String defaultDriverPay,
        @NotBlank @Pattern(regexp="PER_TRIP|PER_KM|PER_TONNE|PER_PALLET|PER_DAY|FIXED_LANE|MIXED_TARIFF") String defaultRateBasis,
        @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=4) BigDecimal fuelSurcharge,
        @Min(0) @Max(365) int paymentTermsDays,boolean independentApprover,
        @NotNull @DecimalMin("0") @Digits(integer=14,fraction=2) BigDecimal approvalThreshold,
        @Pattern(regexp="PER_TRIP_CLOSE|DAILY|WEEKLY|BIWEEKLY|MONTHLY") String settlementCycle,
        @Pattern(regexp="INHERIT|AUTO|DMY|MDY|ISO") String dateFormat,
        @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=4) BigDecimal taxRateOverride) { }
}

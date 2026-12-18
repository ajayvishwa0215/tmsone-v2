package com.tmsone.platform.commercial;

import static com.tmsone.platform.commercial.CommercialBillingStore.*;

import com.tmsone.platform.settings.OperatingSettings;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MainLegCarrierSettlement {
    private final CommercialBillingStore store;
    private final JdbcTemplate jdbc;
    private final OperatingSettings operating;

    MainLegCarrierSettlement(CommercialBillingStore store, JdbcTemplate jdbc, OperatingSettings operating) {
        this.store = store;
        this.jdbc = jdbc;
        this.operating = operating;
    }

    public record Created(UUID id, String reference) { }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID tenantId, UUID branchId, UUID orderId) {
        var booked = jdbc.queryForList("""
            SELECT order_id FROM transport_multimodal_shipments
            WHERE tenant_id=? AND branch_id=? AND order_id=? FOR UPDATE
            """, UUID.class, tenantId, branchId, orderId);
        if (booked.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Multimodal shipment not found in this branch");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Created create(UUID tenantId, UUID branchId, UUID actorId, UUID orderId, UUID intakeId,
                          UUID carrierId, LocalDate serviceDate, String currency, BigDecimal amount, String invoiceReference) {
        lock(tenantId, branchId, orderId);
        var defaults = jdbc.queryForMap("""
            SELECT t.currency,coalesce(b.tax_rate_override,t.tax_rate) AS tax_rate,t.name,t.country_code,b.timezone
            FROM branches b JOIN tenants t ON t.id=b.tenant_id WHERE (t.id,b.id)=(?,?)
            """, tenantId, branchId);
        var scope = new Scope(tenantId, branchId, actorId, (String) defaults.get("currency"),
            (BigDecimal) defaults.get("tax_rate"), (String) defaults.get("name"), ZoneId.of((String) defaults.get("timezone")),
            ((String) defaults.get("country_code")).strip());
        if (serviceDate == null || serviceDate.isAfter(scope.today()) || amount == null || amount.signum() <= 0
                || !scope.currency().equalsIgnoreCase(currency)) {
            throw invalid("Review the invoice service date, amount and branch currency before settlement");
        }
        String source = clean(invoiceReference);
        if (source == null) throw invalid("Enter the carrier invoice number");
        var carrier = store.one(scope, "Active carrier", """
            SELECT name,payment_terms_days FROM digital_carriers
            WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id AND status='ACTIVE'
            FOR SHARE
            """, "id",carrierId);
        String payee = (String) carrier.get("name");
        rejectDuplicateInvoice(store, scope, carrierId, payee, source, true);
        requireRecordedActual(scope, orderId, scope.currency(), amount, source);
        var existing = store.rows(scope, """
            SELECT 1 FROM commercial_settlements WHERE tenant_id=:tenant AND branch_id=:branch
                AND main_leg_order_id=:order AND status<>'VOID'
            """, "order", orderId);
        if (!existing.isEmpty()) throw problem("MAIN_LEG_SETTLEMENT_EXISTS", "This shipment already has a carrier settlement for its main leg");

        String cycle = operating.defaults(scope.tenant(),scope.branch()).settlementCycle();
        Number terms = (Number) carrier.get("paymentTermsDays");
        LocalDate paymentDue = terms == null ? OperatingSettings.settlementDueOn(serviceDate, cycle) : serviceDate.plusDays(terms.intValue());
        UUID id;
        try {
            id = store.insert(scope, """
                INSERT INTO commercial_settlements(tenant_id,branch_id,main_leg_order_id,main_leg_invoice_id,
                    carrier_id,payee_type,payee_name,currency,service_on,pay_basis,units,unit_rate,base_amount,
                    allowances,deductions,net_amount,source_reference,created_by,settlement_cycle,payment_due_on,carrier_terms_days)
                VALUES (:tenant,:branch,:order,:invoice,:carrier,'CARRIER',:payee,:currency,:service,'FIXED',1,
                    :amount,:amount,0,0,:amount,:source,:actor,:cycle,:due,:terms) RETURNING id
                """, "order",orderId, "invoice",intakeId, "carrier",carrierId, "payee",payee,
                "currency",scope.currency(), "service",serviceDate, "amount",amount, "source",source,
                "cycle",cycle,"due",paymentDue,"terms",terms);
        } catch (DuplicateKeyException duplicate) {
            throw problem("MAIN_LEG_SETTLEMENT_EXISTS", "This shipment or carrier invoice already has a settlement");
        }
        store.settlementEvent(scope, id, "CREATED", null);
        var settlement = store.one(scope,"Settlement", """
            SELECT reference FROM commercial_settlements WHERE tenant_id=:tenant AND branch_id=:branch AND id=:id
            """, "id", id);
        return new Created(id,(String) settlement.get("reference"));
    }

    void requireRecordedActual(Scope scope, UUID orderId, String currency, BigDecimal amount, String reference) {
        var costs = store.rows(scope, """
            SELECT amount,currency,reference FROM transport_multimodal_main_costs
            WHERE tenant_id=:tenant AND branch_id=:branch AND order_id=:order AND kind='ACTUAL'
            """, "order",orderId);
        if (costs.isEmpty()) throw problem("MAIN_LEG_COST_REQUIRED", "Record the actual main-leg cost before creating or paying the settlement");
        var cost = costs.getFirst();
        if (!scope.currency().equals(currency) || !currency.equals(cost.get("currency"))
                || amount.compareTo(decimal(cost,"amount")) != 0 || !reference.equalsIgnoreCase((String) cost.get("reference"))) {
            throw problem("MAIN_LEG_COST_MISMATCH", "The recorded main-leg cost must match this invoice number, currency and amount");
        }
    }

    static void rejectDuplicateInvoice(CommercialBillingStore store, Scope scope, UUID carrier, String payee,
                                       String reference, boolean creatingMainLeg) {
        var matches = store.rows(scope, """
            SELECT pg_advisory_xact_lock(hashtextextended(concat_ws('|','tmsone-carrier-settlement',
                cast(:tenant AS text),cast(:branch AS text),lower(cast(:reference AS text))),0))
            """, "reference",reference);
        if (matches.isEmpty()) throw new IllegalStateException("Carrier invoice lock was not acquired");
        var duplicate = store.rows(scope, """
            SELECT 1 FROM commercial_settlements WHERE tenant_id=:tenant AND branch_id=:branch
                AND payee_type='CARRIER' AND status<>'VOID' AND lower(btrim(source_reference))=lower(:reference)
                AND (carrier_id=cast(:carrier as uuid) OR lower(btrim(payee_name))=lower(:payee))
                AND (cast(:main AS boolean) OR main_leg_order_id IS NOT NULL) LIMIT 1
            """, "reference",reference,"carrier",carrier,"payee",payee,"main",creatingMainLeg);
        if (!duplicate.isEmpty()) throw problem("MAIN_LEG_SETTLEMENT_EXISTS", "An active carrier settlement already uses this invoice number");
    }

    static ResponseStatusException problem(String code, String detail) {
        var error = new ResponseStatusException(HttpStatus.CONFLICT,detail);
        error.getBody().setProperty("code",code);
        return error;
    }
}

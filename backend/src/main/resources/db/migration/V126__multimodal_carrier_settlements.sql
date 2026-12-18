ALTER TABLE commercial_settlements
    ALTER COLUMN trip_id DROP NOT NULL,
    ADD COLUMN main_leg_order_id uuid,
    ADD COLUMN main_leg_invoice_id uuid,
    ADD CONSTRAINT settlement_main_leg_shipment_fk
        FOREIGN KEY (tenant_id,branch_id,main_leg_order_id)
        REFERENCES transport_multimodal_shipments (tenant_id,branch_id,order_id),
    ADD CONSTRAINT settlement_main_leg_invoice_fk
        FOREIGN KEY (tenant_id,branch_id,main_leg_invoice_id)
        REFERENCES document_intake (tenant_id,branch_id,id),
    ADD CONSTRAINT settlement_road_or_main_leg_check CHECK (
        (trip_id IS NOT NULL AND main_leg_order_id IS NULL AND main_leg_invoice_id IS NULL)
        OR (trip_id IS NULL AND main_leg_order_id IS NOT NULL AND main_leg_invoice_id IS NOT NULL
            AND payee_type='CARRIER' AND carrier_id IS NOT NULL AND vehicle_id IS NULL
            AND carrier_recovery_id IS NULL AND driver_split_basis IS NULL AND driver_assignment_evidence IS NULL
            AND pay_basis='FIXED' AND units=1 AND allowances=0 AND deductions=0 AND net_amount>0
            AND source_reference IS NOT NULL AND btrim(source_reference)<>''));

CREATE UNIQUE INDEX commercial_active_main_leg_settlement_idx
    ON commercial_settlements (tenant_id,branch_id,main_leg_order_id)
    WHERE main_leg_order_id IS NOT NULL AND status<>'VOID';

CREATE UNIQUE INDEX commercial_main_leg_invoice_settlement_idx
    ON commercial_settlements (tenant_id,branch_id,main_leg_invoice_id)
    WHERE main_leg_invoice_id IS NOT NULL;

CREATE OR REPLACE VIEW commercial_cost_sources AS
SELECT f.tenant_id,f.branch_id,f.source_id,f.source_type,
       COALESCE(f.trip_id,w.trip_id,pw.trip_id) AS trip_id,f.vehicle_id,f.category,f.incurred_on,f.amount,
       'ACTUAL'::text AS kind,f.reference,NULL::varchar AS notes,false AS reversible
FROM fleet_cost_entries f
LEFT JOIN fleet_work_orders w ON (w.tenant_id,w.branch_id,w.id)=(f.tenant_id,f.branch_id,f.source_id)
    AND f.source_type IN ('WORKSHOP_LABOUR','WORKSHOP_EXPENSE')
LEFT JOIN fleet_stock_movements m ON (m.tenant_id,m.branch_id,m.id)=(f.tenant_id,f.branch_id,f.source_id)
    AND f.source_type IN ('PART_ISSUE','PART_RETURN')
LEFT JOIN fleet_work_orders pw ON (pw.tenant_id,pw.branch_id,pw.id)=(m.tenant_id,m.branch_id,m.job_id)
UNION ALL
SELECT a.tenant_id,a.branch_id,a.id,
       CASE WHEN a.reversal_of IS NULL THEN 'MANUAL_COST' ELSE 'MANUAL_REVERSAL' END,
       a.trip_id,COALESCE(a.vehicle_id,t.vehicle_id),a.category,a.incurred_on,a.amount,
       'ACTUAL',a.reference,a.notes,
       a.reversal_of IS NULL AND NOT EXISTS (
           SELECT 1 FROM commercial_cost_actuals r
           WHERE (r.tenant_id,r.branch_id,r.reversal_of)=(a.tenant_id,a.branch_id,a.id))
FROM commercial_cost_actuals a
LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(a.tenant_id,a.branch_id,a.trip_id)
UNION ALL
-- The recorded rail or water actual is the expense. Its settlement only records the payable and payment.
SELECT s.tenant_id,s.branch_id,s.id,'SETTLEMENT',
       s.trip_id,COALESCE(s.vehicle_id,t.vehicle_id),
       CASE WHEN s.payee_type='DRIVER' THEN 'DRIVER' ELSE 'SUBCONTRACTOR' END,
       s.service_on,s.net_amount,'ACTUAL',s.reference,NULL,false
FROM commercial_settlements s
JOIN tenants tenant ON tenant.id=s.tenant_id AND tenant.currency=s.currency
LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
WHERE s.trip_id IS NOT NULL AND s.status IN ('APPROVED','SETTLED') AND s.net_amount<>0
UNION ALL
SELECT t.tenant_id,t.branch_id,t.id,
       CASE WHEN e.trip_id IS NULL THEN 'TRIP_PLAN' ELSE 'COMMERCIAL_ESTIMATE' END,
       t.id,t.vehicle_id,c.category,
       COALESCE(t.planned_dispatch_at::date,(t.created_at AT TIME ZONE b.timezone)::date),
       COALESCE(e.amount,original.amount),'ESTIMATE',t.reference,e.notes,false
FROM transport_trips t
JOIN branches b ON (b.tenant_id,b.id)=(t.tenant_id,t.branch_id)
CROSS JOIN commercial_cost_categories c
LEFT JOIN LATERAL (
    VALUES ('FUEL',t.estimated_fuel),('DRIVER',t.estimated_driver_pay),
           ('TOLLS',t.estimated_tolls),('OTHER',t.estimated_other)
) original(category,amount) ON original.category=c.category
LEFT JOIN commercial_cost_estimates e ON (e.tenant_id,e.branch_id,e.trip_id,e.category)=(t.tenant_id,t.branch_id,t.id,c.category)
WHERE t.status<>'CANCELLED' AND (e.trip_id IS NOT NULL OR original.amount>0);

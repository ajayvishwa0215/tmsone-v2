CREATE VIEW commercial_cost_categories AS
SELECT category, sequence,
       CASE WHEN truck_default THEN 'TRUCK_ONLY' ELSE 'TRIP_ONLY' END AS default_mode,
       CASE WHEN truck_default THEN 0::numeric(5,2) ELSE 100::numeric(5,2) END AS default_trip_share
FROM (VALUES
    ('FUEL', 1, false), ('DRIVER', 2, false), ('MAINTENANCE', 3, false),
    ('PARTS', 4, false), ('LABOUR', 5, false), ('TYRES', 6, false),
    ('TOLLS', 7, false), ('SUBCONTRACTOR', 8, false), ('LOADING', 9, false),
    ('UNLOADING', 10, false), ('INSURANCE', 11, true), ('LEASE_DEPRECIATION', 12, true),
    ('OWNERSHIP', 13, true), ('OTHER', 14, false)
) AS options(category,sequence,truck_default);

CREATE TABLE commercial_cost_rules (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    category varchar(24) NOT NULL CHECK (category IN (
        'FUEL','DRIVER','MAINTENANCE','PARTS','LABOUR','TYRES','TOLLS','SUBCONTRACTOR','LOADING',
        'UNLOADING','INSURANCE','LEASE_DEPRECIATION','OWNERSHIP','OTHER')),
    mode varchar(12) NOT NULL CHECK (mode IN ('TRIP_ONLY','TRUCK_ONLY','SPLIT')),
    trip_share numeric(5,2) NOT NULL CHECK (trip_share BETWEEN 0 AND 100),
    unlinked_basis varchar(8) NOT NULL CHECK (unlinked_basis IN ('NONE','DISTANCE','EQUAL')),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,category),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    CHECK ((mode='TRIP_ONLY' AND trip_share=100) OR (mode='TRUCK_ONLY' AND trip_share=0 AND unlinked_basis='NONE')
        OR (mode='SPLIT' AND trip_share>0 AND trip_share<100))
);

CREATE TABLE commercial_cost_estimates (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid NOT NULL,
    category varchar(24) NOT NULL CHECK (category IN (
        'FUEL','DRIVER','MAINTENANCE','PARTS','LABOUR','TYRES','TOLLS','SUBCONTRACTOR','LOADING',
        'UNLOADING','INSURANCE','LEASE_DEPRECIATION','OWNERSHIP','OTHER')),
    amount numeric(16,2) NOT NULL CHECK (amount >= 0),
    notes varchar(2000),
    updated_by uuid NOT NULL REFERENCES app_users(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id,branch_id,trip_id,category),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id)
);

CREATE TABLE commercial_cost_actuals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    trip_id uuid,
    vehicle_id uuid,
    category varchar(24) NOT NULL CHECK (category IN (
        'FUEL','DRIVER','MAINTENANCE','PARTS','LABOUR','TYRES','TOLLS','SUBCONTRACTOR','LOADING',
        'UNLOADING','INSURANCE','LEASE_DEPRECIATION','OWNERSHIP','OTHER')),
    incurred_on date NOT NULL,
    amount numeric(16,2) NOT NULL,
    reference varchar(240) NOT NULL,
    notes varchar(2000),
    reversal_of uuid,
    posted_by uuid NOT NULL REFERENCES app_users(id),
    posted_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant_id,branch_id,id),
    UNIQUE (tenant_id,branch_id,reversal_of),
    FOREIGN KEY (tenant_id,branch_id) REFERENCES branches(tenant_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id) REFERENCES transport_trips(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,vehicle_id) REFERENCES transport_resources(tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,reversal_of) REFERENCES commercial_cost_actuals(tenant_id,branch_id,id),
    CHECK (trip_id IS NOT NULL OR vehicle_id IS NOT NULL),
    CHECK ((reversal_of IS NULL AND amount>0) OR (reversal_of IS NOT NULL AND amount<0))
);
CREATE UNIQUE INDEX commercial_actual_reference_uq
    ON commercial_cost_actuals(tenant_id,branch_id,category,lower(reference)) WHERE reversal_of IS NULL;
CREATE INDEX commercial_actual_date_idx ON commercial_cost_actuals(tenant_id,branch_id,incurred_on);
CREATE INDEX transport_trip_vehicle_dispatch_idx
    ON transport_trips(tenant_id,branch_id,vehicle_id,planned_dispatch_at)
    WHERE vehicle_id IS NOT NULL AND status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED');
CREATE INDEX transport_trip_trailer_dispatch_idx
    ON transport_trips(tenant_id,branch_id,trailer_id,planned_dispatch_at)
    WHERE trailer_id IS NOT NULL AND status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED');

CREATE VIEW commercial_cost_sources AS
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
SELECT s.tenant_id,s.branch_id,s.id,'SETTLEMENT',
       s.trip_id,COALESCE(s.vehicle_id,t.vehicle_id),
       CASE WHEN s.payee_type='DRIVER' THEN 'DRIVER' ELSE 'SUBCONTRACTOR' END,
       s.service_on,s.net_amount,'ACTUAL',s.reference,NULL,false
FROM commercial_settlements s
JOIN tenants tenant ON tenant.id=s.tenant_id AND tenant.currency=s.currency
LEFT JOIN transport_trips t ON (t.tenant_id,t.branch_id,t.id)=(s.tenant_id,s.branch_id,s.trip_id)
WHERE s.status IN ('APPROVED','SETTLED') AND s.net_amount<>0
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

-- Split a source once at its booked precision. Cumulative rounding assigns every cent
-- when dividing a trip share among several eligible trips, including negative credits.
CREATE VIEW commercial_cost_facts AS
SELECT s.tenant_id,s.branch_id,s.source_id,s.source_type,
       a.trip_id,s.vehicle_id,s.category,s.incurred_on,a.amount,
       s.kind,a.bucket,a.method,s.reference,s.notes,s.reversible
FROM commercial_cost_sources s
JOIN commercial_cost_categories c ON c.category=s.category
LEFT JOIN commercial_cost_rules r ON (r.tenant_id,r.branch_id,r.category)=(s.tenant_id,s.branch_id,s.category)
CROSS JOIN LATERAL (
    SELECT round(s.amount*COALESCE(r.trip_share,c.default_trip_share)/100,2) AS target,
           COALESCE(r.unlinked_basis,'NONE') AS spread
) p
CROSS JOIN LATERAL (
    WITH candidate AS (
        SELECT t.id,
               CASE WHEN p.spread='DISTANCE' THEN route.distance_km ELSE 1::numeric END AS weight
        FROM transport_trips t
        LEFT JOIN transport_routes route ON (route.tenant_id,route.branch_id,route.trip_id)=(t.tenant_id,t.branch_id,t.id)
        WHERE s.trip_id IS NULL AND s.vehicle_id IS NOT NULL AND s.kind='ACTUAL' AND p.target<>0
          AND p.spread<>'NONE' AND (t.tenant_id,t.branch_id)=(s.tenant_id,s.branch_id)
          AND s.vehicle_id IN (t.vehicle_id,t.trailer_id)
          AND t.status IN ('DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED','CLOSED')
          AND t.planned_dispatch_at >= date_trunc('month',s.incurred_on::timestamp)
          AND t.planned_dispatch_at < date_trunc('month',s.incurred_on::timestamp)+interval '1 month'
          AND (p.spread='EQUAL' OR route.distance_km>0)
    ), weighted AS (
        SELECT id,weight,
               sum(weight) OVER (ORDER BY id ROWS UNBOUNDED PRECEDING) AS cumulative,
               sum(weight) OVER () AS total
        FROM candidate
    )
    SELECT s.trip_id AS trip_id,
           CASE WHEN s.kind='ESTIMATE' THEN s.amount ELSE p.target END AS amount,
           'TRIP'::text AS bucket,'DIRECT'::text AS method
    WHERE s.trip_id IS NOT NULL AND (s.kind='ESTIMATE' OR p.target<>0)
    UNION ALL
    SELECT id, round(p.target*cumulative/total,2)-round(p.target*(cumulative-weight)/total,2),
           'TRIP',p.spread
    FROM weighted
    WHERE round(p.target*cumulative/total,2)<>round(p.target*(cumulative-weight)/total,2)
    UNION ALL
    SELECT s.trip_id,
           s.amount-CASE WHEN s.trip_id IS NOT NULL OR EXISTS(SELECT 1 FROM candidate) THEN p.target ELSE 0 END,
           CASE WHEN s.vehicle_id IS NULL THEN 'UNASSIGNED' ELSE 'TRUCK' END,
           CASE WHEN s.vehicle_id IS NULL THEN 'UNASSIGNED' ELSE 'VEHICLE_RESIDUAL' END
    WHERE s.kind='ACTUAL'
      AND s.amount-CASE WHEN s.trip_id IS NOT NULL OR EXISTS(SELECT 1 FROM candidate) THEN p.target ELSE 0 END<>0
) a;

ALTER TABLE transport_resources
  ADD COLUMN ownership varchar(20) CHECK (ownership IN ('OWNED','LEASED','SUBCONTRACTED')),
  ADD COLUMN in_service_date date,
  ADD COLUMN acquisition_cost numeric(16,2) CHECK (acquisition_cost >= 0),
  ADD COLUMN odometer_km bigint CHECK (odometer_km >= 0),
  ADD COLUMN vehicle_class varchar(20) CHECK (vehicle_class IN ('PRIME_MOVER','TRAILER','REFRIGERATED','FLATBED','TANKER','LOWBED','BOX_TRUCK','OTHER')),
  ADD COLUMN insurance_expiry date,
  ADD COLUMN vin varchar(40),
  ADD COLUMN configuration varchar(240),
  ADD COLUMN license_number varchar(80),
  ADD COLUMN qualification varchar(180),
  ADD COLUMN phone varchar(50),
  ADD COLUMN email varchar(254),
  ADD COLUMN medical_expiry date,
  ADD COLUMN pay_basis varchar(20) CHECK (pay_basis IN ('SALARY','PER_TRIP','PER_DAY','PER_KM','HOURLY')),
  ADD COLUMN pay_rate numeric(16,2) CHECK (pay_rate >= 0),
  ADD COLUMN emergency_contact varchar(180),
  ADD COLUMN fleet_notes varchar(4000),
  ADD COLUMN fleet_availability_state varchar(24) CHECK (fleet_availability_state IN ('AVAILABLE','ON_TRIP','WORKSHOP','INSPECTION_HOLD','OUT_OF_SERVICE','OFF_DUTY'));

CREATE UNIQUE INDEX fleet_vehicle_vin_unique ON transport_resources (tenant_id, upper(vin)) WHERE vin IS NOT NULL;
CREATE UNIQUE INDEX fleet_driver_licence_unique ON transport_resources (tenant_id, upper(license_number)) WHERE kind = 'DRIVER' AND license_number IS NOT NULL;

CREATE TABLE fleet_availability_history (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL,
  branch_id uuid NOT NULL,
  resource_id uuid NOT NULL,
  previous_state varchar(24) NOT NULL,
  new_state varchar(24) NOT NULL CHECK (new_state IN ('AVAILABLE','ON_TRIP','WORKSHOP','INSPECTION_HOLD','OUT_OF_SERVICE','OFF_DUTY')),
  effective_from timestamptz NOT NULL,
  reason varchar(40) NOT NULL CHECK (reason IN ('TRIP_ASSIGNMENT','WORKSHOP_REPAIR','INSPECTION','BREAKDOWN','COMPLIANCE_HOLD','SHIFT','OTHER')),
  related_trip_id uuid,
  related_work_order varchar(120),
  notes varchar(2000),
  actor_user_id uuid NOT NULL REFERENCES app_users(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (tenant_id, branch_id, resource_id) REFERENCES transport_resources (tenant_id, branch_id, id),
  FOREIGN KEY (tenant_id, branch_id, related_trip_id) REFERENCES transport_trips (tenant_id, branch_id, id)
);

CREATE INDEX fleet_availability_resource_history ON fleet_availability_history (tenant_id, branch_id, resource_id, effective_from DESC, created_at DESC);

CREATE TABLE fleet_compliance_rules (
  tenant_id uuid NOT NULL,
  branch_id uuid NOT NULL,
  reminder_days integer NOT NULL CHECK (reminder_days BETWEEN 0 AND 365),
  attention_days integer NOT NULL CHECK (attention_days BETWEEN 0 AND reminder_days),
  urgent_days integer NOT NULL CHECK (urgent_days BETWEEN 0 AND attention_days),
  block_expired_documents boolean NOT NULL,
  block_critical_defects boolean NOT NULL,
  require_closure_evidence boolean NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, branch_id),
  FOREIGN KEY (tenant_id, branch_id) REFERENCES branches (tenant_id, id)
);

CREATE SEQUENCE fleet_compliance_ref_seq START WITH 1001;

CREATE TABLE fleet_compliance_records (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL,
  branch_id uuid NOT NULL,
  resource_id uuid NOT NULL,
  parent_id uuid,
  reference varchar(32) NOT NULL DEFAULT ('FCR-' || nextval('fleet_compliance_ref_seq')),
  record_type varchar(16) NOT NULL CHECK (record_type IN ('DOCUMENT','INSPECTION','INCIDENT')),
  requirement varchar(180) NOT NULL,
  due_date date NOT NULL,
  valid_until date,
  priority varchar(16) NOT NULL CHECK (priority IN ('NORMAL','MEDIUM','HIGH','CRITICAL')),
  status varchar(24) NOT NULL CHECK (status IN ('OPEN','SCHEDULED','EVIDENCE_REQUIRED','UNDER_REVIEW','VALID','RESOLVED')),
  owner varchar(180) NOT NULL,
  external_reference varchar(120),
  notes varchar(4000),
  blocking boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, branch_id, id),
  UNIQUE (tenant_id, branch_id, reference),
  FOREIGN KEY (tenant_id, branch_id, resource_id) REFERENCES transport_resources (tenant_id, branch_id, id),
  FOREIGN KEY (tenant_id, branch_id, parent_id) REFERENCES fleet_compliance_records (tenant_id, branch_id, id)
);

CREATE INDEX fleet_compliance_branch_register ON fleet_compliance_records (tenant_id, branch_id, due_date, status);
CREATE INDEX fleet_compliance_dispatch_blocks ON fleet_compliance_records (tenant_id, branch_id, resource_id) WHERE blocking AND status <> 'RESOLVED';

CREATE TABLE fleet_compliance_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL,
  branch_id uuid NOT NULL,
  compliance_id uuid NOT NULL,
  event_type varchar(32) NOT NULL,
  detail varchar(4000),
  actor_user_id uuid REFERENCES app_users(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (tenant_id, branch_id, compliance_id) REFERENCES fleet_compliance_records (tenant_id, branch_id, id)
);

CREATE INDEX fleet_compliance_event_history ON fleet_compliance_events (tenant_id, branch_id, compliance_id, created_at DESC);

CREATE TABLE fleet_compliance_evidence (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL,
  branch_id uuid NOT NULL,
  compliance_id uuid NOT NULL,
  file_name varchar(180) NOT NULL,
  content_type varchar(32) NOT NULL,
  payload bytea NOT NULL CHECK (octet_length(payload) BETWEEN 1 AND 8388608),
  description varchar(500),
  actor_user_id uuid NOT NULL REFERENCES app_users(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (tenant_id, branch_id, compliance_id) REFERENCES fleet_compliance_records (tenant_id, branch_id, id)
);

CREATE INDEX fleet_compliance_evidence_register ON fleet_compliance_evidence (tenant_id, branch_id, compliance_id, created_at DESC);

-- The seeded fleet remains the same set of resources used in transport.
UPDATE transport_resources r SET
  ownership = s.ownership, odometer_km = s.odometer, in_service_date = (now() AT TIME ZONE 'Asia/Dubai')::date - s.service_days,
  vehicle_class = s.vehicle_class, insurance_expiry = (now() AT TIME ZONE 'Asia/Dubai')::date + s.insurance_days,
  configuration = s.configuration
FROM (VALUES
  ('DXB 48219','OWNED',42810,610,'PRIME_MOVER',120,'Volvo tractor with fifth wheel'),
  ('DXB 31907','LEASED',78224,520,'PRIME_MOVER',81,'Mercedes tractor with fifth wheel'),
  ('DXB 66012','OWNED',136200,890,'PRIME_MOVER',300,'MAN tractor with fifth wheel'),
  ('T-104','OWNED',61500,650,'TRAILER',180,'13.6 m curtain-side'),
  ('T-088','LEASED',75400,550,'REFRIGERATED',180,'Temperature controlled trailer'),
  ('T-091','OWNED',72810,610,'FLATBED',180,'26 t flatbed trailer'),
  ('T-126','SUBCONTRACTED',96500,740,'TANKER',180,'Liquid bulk tanker'),
  ('AUH 77541','OWNED',163090,980,'FLATBED',200,'Rigid flatbed truck'),
  ('SHJ 48175','OWNED',66800,550,'BOX_TRUCK',180,'Rigid box truck')
) AS s(code, ownership, odometer, service_days, vehicle_class, insurance_days, configuration)
JOIN transport_resources seeded ON seeded.code = s.code
JOIN tenants t ON t.id = seeded.tenant_id AND t.code IN ('GULF-TRANS','DESERT-LINE')
WHERE r.id = seeded.id AND r.kind IN ('VEHICLE','TRAILER');

UPDATE transport_resources r SET qualification = 'Heavy vehicle', pay_basis = 'PER_TRIP'
FROM tenants t
WHERE t.id = r.tenant_id AND t.code IN ('GULF-TRANS','DESERT-LINE') AND r.kind = 'DRIVER'
  AND r.code IN ('DRV-104','DRV-105','DRV-106','DRV-107','DRV-201');

INSERT INTO fleet_compliance_records (tenant_id, branch_id, resource_id, record_type, requirement, due_date, valid_until, priority, status, owner, external_reference, notes, blocking)
SELECT r.tenant_id, r.branch_id, r.id, demo.record_type, demo.requirement,
       (now() AT TIME ZONE 'Asia/Dubai')::date + demo.offset_days,
       CASE WHEN demo.status = 'VALID' THEN (now() AT TIME ZONE 'Asia/Dubai')::date + demo.offset_days END,
       demo.priority, demo.status, demo.owner, demo.external_reference, demo.notes, demo.blocking
FROM transport_resources r
JOIN tenants t ON t.id = r.tenant_id AND t.code = 'GULF-TRANS'
JOIN (VALUES
  ('DRV-105','DOCUMENT','Heavy vehicle licence',14,'HIGH','EVIDENCE_REQUIRED','Fleet Compliance','LIC-027','Renewal evidence pending.',true),
  ('DXB 48219','DOCUMENT','Vehicle registration',120,'NORMAL','VALID','Fleet Compliance','REG-48219','Registration recorded for the sample vehicle.',true),
  ('DXB 66012','INSPECTION','Defect re-inspection',0,'CRITICAL','OPEN','Workshop · Bay 2','INS-771','Vehicle remains in workshop pending re-inspection.',true)
) AS demo(code,record_type,requirement,offset_days,priority,status,owner,external_reference,notes,blocking) ON r.code = demo.code;

INSERT INTO fleet_compliance_events (tenant_id,branch_id,compliance_id,event_type,detail)
SELECT tenant_id,branch_id,id,'CREATED','Sample record created' FROM fleet_compliance_records;

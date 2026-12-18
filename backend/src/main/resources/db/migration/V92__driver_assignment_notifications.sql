CREATE TABLE digital_driver_assignment_notifications (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    id uuid NOT NULL DEFAULT gen_random_uuid(),
    trip_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    assignment_role varchar(8) NOT NULL CHECK (assignment_role IN ('PRIMARY','HELPER')),
    kind varchar(12) NOT NULL CHECK (kind IN ('ASSIGNED','UPDATED')),
    planned_dispatch_at timestamp,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id,branch_id,id),
    FOREIGN KEY (tenant_id,branch_id,trip_id)
        REFERENCES transport_trips(tenant_id,branch_id,id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id,branch_id,driver_id)
        REFERENCES transport_resources(tenant_id,branch_id,id) ON DELETE CASCADE
);

CREATE INDEX digital_driver_assignment_notification_inbox_idx
    ON digital_driver_assignment_notifications (tenant_id,branch_id,driver_id,created_at DESC,id);

CREATE TABLE digital_driver_assignment_reads (
    tenant_id uuid NOT NULL,
    branch_id uuid NOT NULL,
    notification_id uuid NOT NULL,
    user_id uuid NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    read_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id,branch_id,notification_id,user_id),
    FOREIGN KEY (tenant_id,branch_id,notification_id)
        REFERENCES digital_driver_assignment_notifications(tenant_id,branch_id,id) ON DELETE CASCADE
);

INSERT INTO digital_driver_assignment_notifications
    (tenant_id,branch_id,trip_id,driver_id,assignment_role,kind,planned_dispatch_at,created_at)
SELECT t.tenant_id,t.branch_id,t.id,recipient.driver_id,recipient.role,'ASSIGNED',t.planned_dispatch_at,
       greatest(t.created_at,history.created_at)
FROM transport_trips t
CROSS JOIN LATERAL (VALUES (t.driver_id,'PRIMARY'), (t.helper_id,'HELPER')) recipient(driver_id,role)
LEFT JOIN LATERAL (
    SELECT max(e.created_at) AS created_at FROM transport_events e
    WHERE (e.tenant_id,e.branch_id,e.trip_id)=(t.tenant_id,t.branch_id,t.id)
      AND e.event_type IN ('PLANNED','ASSIGNMENT_CHANGED')
) history ON true
WHERE t.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
  AND t.driver_id IS NOT NULL AND recipient.driver_id IS NOT NULL;

CREATE FUNCTION tmsone_record_driver_assignment_notification() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog
AS $$
DECLARE
    previous_driver uuid;
    previous_helper uuid;
BEGIN
    IF NEW.status NOT IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
        OR NEW.driver_id IS NULL THEN RETURN NEW; END IF;
    IF TG_OP='UPDATE' THEN
        IF OLD.status IN ('PLANNED','DISPATCHED','IN_TRANSIT','DELAYED','DELIVERED')
            AND OLD.driver_id IS NOT NULL THEN
            IF (OLD.driver_id,OLD.helper_id,OLD.vehicle_id,OLD.trailer_id,OLD.planned_dispatch_at)
                IS NOT DISTINCT FROM
                (NEW.driver_id,NEW.helper_id,NEW.vehicle_id,NEW.trailer_id,NEW.planned_dispatch_at)
                THEN RETURN NEW;
            END IF;
            previous_driver := OLD.driver_id;
            previous_helper := OLD.helper_id;
        END IF;
    END IF;
    INSERT INTO public.digital_driver_assignment_notifications
        (tenant_id,branch_id,trip_id,driver_id,assignment_role,kind,planned_dispatch_at)
    SELECT NEW.tenant_id,NEW.branch_id,NEW.id,recipient.driver_id,recipient.role,
        CASE WHEN recipient.driver_id IN (previous_driver,previous_helper) THEN 'UPDATED' ELSE 'ASSIGNED' END,
        NEW.planned_dispatch_at
    FROM (VALUES (NEW.driver_id,'PRIMARY'), (NEW.helper_id,'HELPER')) recipient(driver_id,role)
    WHERE recipient.driver_id IS NOT NULL;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tmsone_driver_assignment_notification
AFTER INSERT OR UPDATE OF status,driver_id,helper_id,vehicle_id,trailer_id,planned_dispatch_at ON transport_trips
FOR EACH ROW EXECUTE FUNCTION tmsone_record_driver_assignment_notification();

SELECT tmsone_apply_branch_policies();

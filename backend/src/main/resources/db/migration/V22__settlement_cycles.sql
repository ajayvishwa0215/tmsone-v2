ALTER TABLE branch_operating_settings ADD COLUMN settlement_cycle varchar(16) NOT NULL DEFAULT 'PER_TRIP_CLOSE'
    CHECK (settlement_cycle IN ('PER_TRIP_CLOSE','DAILY','WEEKLY','BIWEEKLY','MONTHLY'));

ALTER TABLE commercial_settlements ADD COLUMN settlement_cycle varchar(16) NOT NULL DEFAULT 'PER_TRIP_CLOSE'
    CHECK (settlement_cycle IN ('PER_TRIP_CLOSE','DAILY','WEEKLY','BIWEEKLY','MONTHLY'));
ALTER TABLE commercial_settlements ADD COLUMN payment_due_on date CHECK (payment_due_on >= service_on);

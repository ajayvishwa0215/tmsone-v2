ALTER TABLE fleet_parts_purchase_requests
    ADD COLUMN purchase_order_no varchar(32),
    ADD COLUMN ordered_supplier varchar(180),
    ADD COLUMN ordered_unit_price numeric(16,4),
    ADD COLUMN ordered_currency varchar(3),
    ADD COLUMN ordered_on date,
    ADD COLUMN ordered_by uuid REFERENCES app_users (id),
    ADD CONSTRAINT fleet_purchasing_order_complete CHECK (
        (purchase_order_no IS NULL AND ordered_supplier IS NULL AND ordered_unit_price IS NULL
         AND ordered_currency IS NULL AND ordered_on IS NULL AND ordered_by IS NULL)
        OR (purchase_order_no IS NOT NULL AND ordered_supplier IS NOT NULL AND ordered_unit_price IS NOT NULL
            AND ordered_unit_price > 0 AND ordered_currency IS NOT NULL AND ordered_on IS NOT NULL AND ordered_by IS NOT NULL)
    ),
    ADD CONSTRAINT fleet_purchasing_order_reference UNIQUE (tenant_id, branch_id, purchase_order_no);

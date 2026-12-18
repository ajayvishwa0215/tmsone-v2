ALTER TABLE fleet_stock_movements
    DROP CONSTRAINT fleet_stock_movements_movement_type_check,
    ADD CONSTRAINT fleet_stock_movements_movement_type_check
        CHECK (movement_type IN ('RECEIPT','RESERVE','RELEASE','ISSUE','RETURN','QUARANTINE','PURCHASE_RETURN','OPENING_STOCK'));

ALTER TABLE digital_carriers
  ADD COLUMN payment_terms_days smallint CHECK (payment_terms_days BETWEEN 0 AND 365),
  ADD COLUMN equipment_capabilities text[] NOT NULL DEFAULT '{}'
    CHECK (equipment_capabilities <@ ARRAY['FLATBED','BOX_TRUCK','REEFER','TANKER','LOWBED','CURTAIN_SIDE']),
  ADD COLUMN handles_dangerous_goods boolean NOT NULL DEFAULT false,
  ADD COLUMN cross_border boolean NOT NULL DEFAULT false,
  ADD COLUMN temperature_monitoring boolean NOT NULL DEFAULT false;

ALTER TABLE commercial_settlements ADD COLUMN carrier_terms_days smallint CHECK (carrier_terms_days BETWEEN 0 AND 365);

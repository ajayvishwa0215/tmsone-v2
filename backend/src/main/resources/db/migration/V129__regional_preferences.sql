ALTER TABLE tenants ADD COLUMN date_format varchar(8) NOT NULL DEFAULT 'AUTO' CHECK (date_format IN ('AUTO','DMY','MDY','ISO'));
ALTER TABLE branches ADD COLUMN date_format varchar(8) NOT NULL DEFAULT 'INHERIT' CHECK (date_format IN ('INHERIT','AUTO','DMY','MDY','ISO')),
  ADD COLUMN tax_rate_override numeric(7,4) CHECK (tax_rate_override BETWEEN 0 AND 100);

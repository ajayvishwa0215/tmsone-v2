-- Keep the internal bootstrap code used by release and readiness checks.
UPDATE tenant_groups SET name = 'tmsOne.ai Group'
WHERE code = 'TMSONE-DEMO' AND name = 'tmsOne.ai Demo Group';

UPDATE app_users
SET display_name = CASE username_normalized
    WHEN 'tmsone.staging.admin' THEN 'tmsOne.ai Staging Administrator'
    WHEN 'tmsone.admin' THEN 'tmsOne.ai Local Administrator'
END
WHERE is_platform_admin AND (
    (username_normalized = 'tmsone.staging.admin' AND display_name = 'tmsOne.ai Staging Administrator')
    OR (username_normalized = 'tmsone.admin' AND display_name = 'tmsOne.ai Local Administrator')
);

UPDATE tenant_groups
SET name = 'tmsOne.ai Demo Group'
WHERE code = 'TMSONE-DEMO' AND name = 'tmsOne.ai Demo Group';

ALTER TABLE tenant_feature_flags DROP CONSTRAINT tenant_feature_flags_feature_key_check;

ALTER TABLE tenant_feature_flags ADD CONSTRAINT tenant_feature_flags_feature_key_check CHECK (feature_key IN (
    'ai.assistant', 'ai.agents', 'documents.intake', 'transport.scheduling',
    'collaboration.chat', 'collaboration.chatNotifications', 'notifications.operationalEmail', 'workspace.gridLayouts',
    'workspace.gridFilters', 'workspace.gridExcelExport', 'workspace.executiveDashboardRevenue'
));

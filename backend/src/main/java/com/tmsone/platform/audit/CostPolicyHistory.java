package com.tmsone.platform.audit;

final class CostPolicyHistory {
    private CostPolicyHistory() { }

    // Allocation audit events include the effective previous rule, even when it was a default.
    static final String ACTIVITY_SQL = """
        SELECT a.id,a.event_key,a.occurred_at,a.actor_user_id,u.display_name,'CHANGE',
               jsonb_build_array(jsonb_build_object('field',a.entity_id,
                   'before',changes.before_values,'after',changes.after_values))::text,NULL,NULL
        FROM audit_events a LEFT JOIN app_users u ON u.id=a.actor_user_id
        CROSS JOIN LATERAL (
            SELECT jsonb_object_agg(field,previous) AS before_values,jsonb_object_agg(field,current_value) AS after_values
            FROM (VALUES
                ('allocationMode',a.detail->'previousMode',a.detail->'mode'),
                ('tripShare',a.detail->'previousTripShare',a.detail->'tripShare'),
                ('unlinkedBasis',a.detail->'previousBasis',a.detail->'basis')
            ) AS fields(field,previous,current_value)
            WHERE previous IS DISTINCT FROM current_value
        ) changes
        WHERE :kind='COST_POLICY' AND :id=:branch AND a.tenant_id=:tenant
            AND a.detail->>'branchId'=:branchText AND a.entity_type='commercial_cost_rule'
            AND a.event_key='commercial.allocation.changed' AND changes.after_values IS NOT NULL
        """;
}

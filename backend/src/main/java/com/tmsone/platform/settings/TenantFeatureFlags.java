package com.tmsone.platform.settings;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TenantFeatureFlags {
    public enum Feature {
        ASSISTANT("ai.assistant", "Operations assistant", "مساعد العمليات",
            "Ask tmsOne.ai questions about branch operations and lane activity.",
            "اطرح أسئلة على tmsOne.ai عن عمليات الفرع ونشاط المسارات."),
        AGENTS("ai.agents", "Operations agents", "وكلاء العمليات",
            "Prepare and review agent proposals for trips, driver messages, delivery follow-ups and invoices.",
            "أعِدّ وراجع مقترحات الوكلاء للرحلات ورسائل السائقين ومتابعة التسليم والفواتير."),
        DOCUMENT_INTAKE("documents.intake", "Document intake", "استقبال المستندات",
            "Upload orders, delivery notes and carrier invoices for extraction and field review.",
            "ارفع الطلبات وإشعارات التسليم وفواتير الناقلين لاستخراج البيانات ومراجعة الحقول."),
        SCHEDULING("transport.scheduling", "One-click scheduling", "الجدولة بنقرة واحدة",
            "Propose and apply schedules for your fleet or subcontracted carriers, including agent-assisted trip drafts.",
            "اقترح وطبّق جداول لأسطولك أو للناقلين المتعاقدين، بما في ذلك مسودات الرحلات بمساعدة الوكلاء."),
        TEAM_CHAT("collaboration.chat", "Team chat", "محادثات الفريق",
            "Allow staff in this organisation to open the chat drawer and exchange direct messages.",
            "السماح لموظفي المؤسسة بفتح لوحة المحادثات وتبادل الرسائل المباشرة."),
        CHAT_NOTIFICATIONS("collaboration.chatNotifications", "Chat pop-ups", "إشعارات المحادثة المنبثقة",
            "Allow in-app pop-ups for direct messages when enabled in a user’s preferences.",
            "السماح بالإشعارات المنبثقة للرسائل المباشرة داخل التطبيق وفق تفضيلات المستخدم."),
        OPERATIONAL_EMAIL_ALERTS("notifications.operationalEmail", "Operational email alerts", "تنبيهات العمليات بالبريد الإلكتروني",
            "Allow subscribed users to receive operational alerts for branches they can access.",
            "السماح للمستخدمين المشتركين بتلقي تنبيهات العمليات للفروع المصرّح لهم بالوصول إليها.", false),
        GRID_LAYOUTS("workspace.gridLayouts", "Grid column customization", "تخصيص أعمدة الجداول",
            "Allow users to reorder, resize, show or hide grid columns and save their layouts.",
            "السماح للمستخدمين بإعادة ترتيب أعمدة الجداول وتغيير عرضها وإظهارها أو إخفائها وحفظ تخطيطاتهم.", false),
        GRID_FILTERS("workspace.gridFilters", "Advanced grid filters", "عوامل تصفية متقدمة للجداول",
            "Allow users to apply filters to multiple columns in the same grid.",
            "السماح للمستخدمين بتطبيق عوامل التصفية على عدة أعمدة في الجدول نفسه.", false),
        GRID_EXCEL_EXPORT("workspace.gridExcelExport", "Grid Excel export", "تصدير الجداول إلى Excel",
            "Allow users to export matching rows to Excel in the displayed sort and column order.",
            "السماح للمستخدمين بتصدير الصفوف المطابقة إلى Excel حسب الفرز وترتيب الأعمدة المعروضين.", false),
        EXECUTIVE_DASHBOARD_REVENUE("workspace.executiveDashboardRevenue", "Executive Dashboard revenue", "إيرادات لوحة المعلومات التنفيذية",
            "Show revenue totals, trends and invoice details on Control Tower dashboards for users with Finance view permission.",
            "عرض إجماليات الإيرادات واتجاهاتها وتفاصيل الفواتير في لوحات مركز التحكم للمستخدمين الذين لديهم صلاحية عرض البيانات المالية.", false);

        private final String key;
        private final String labelEn;
        private final String labelAr;
        private final String descriptionEn;
        private final String descriptionAr;
        private final boolean defaultEnabled;

        Feature(String key, String labelEn, String labelAr, String descriptionEn, String descriptionAr) {
            this(key, labelEn, labelAr, descriptionEn, descriptionAr, true);
        }

        Feature(String key, String labelEn, String labelAr, String descriptionEn, String descriptionAr, boolean defaultEnabled) {
            this.key = key;
            this.labelEn = labelEn;
            this.labelAr = labelAr;
            this.descriptionEn = descriptionEn;
            this.descriptionAr = descriptionAr;
            this.defaultEnabled = defaultEnabled;
        }

        private Flag item(State state) {
            return new Flag(key, labelEn, labelAr, descriptionEn, descriptionAr, state.enabled(), state.revision());
        }
    }

    record Flag(String key, String labelEn, String labelAr, String descriptionEn, String descriptionAr,
                boolean enabled, int revision) { }
    private record State(boolean enabled, int revision) { }

    private final JdbcTemplate jdbc;

    TenantFeatureFlags(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Flag> list(UUID tenant) {
        var overrides = jdbc.query("""
            SELECT feature_key,enabled,revision
            FROM tenant_feature_flags WHERE tenant_id=?
            """, rs -> {
                var states = new HashMap<String, State>();
                while (rs.next()) states.put(rs.getString("feature_key"), state(rs));
                return states;
            }, tenant);
        return Arrays.stream(Feature.values())
            .map(feature -> feature.item(overrides.getOrDefault(feature.key, new State(feature.defaultEnabled, 0))))
            .toList();
    }

    public java.util.Set<Feature> enabledFeatures(UUID tenant) {
        var keys = list(tenant).stream().filter(Flag::enabled).map(Flag::key).toList();
        return Arrays.stream(Feature.values()).filter(f -> keys.contains(f.key))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public boolean enabled(UUID tenant, Feature feature) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT COALESCE((SELECT enabled FROM tenant_feature_flags WHERE tenant_id=? AND feature_key=?),?)
            """, Boolean.class, tenant, feature.key, feature.defaultEnabled));
    }

    public void requireEnabled(UUID tenant, Feature feature) {
        if (!enabled(tenant, feature)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                feature.labelEn + " is disabled for this organisation");
        }
    }

    @Transactional
    public Flag configure(UUID tenant, String key, boolean enabled, int revision) {
        Feature feature = Arrays.stream(Feature.values()).filter(item -> item.key.equals(key)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Feature flag not found"));
        jdbc.update("""
            INSERT INTO tenant_feature_flags(tenant_id,feature_key,enabled) VALUES (?,?,?)
            ON CONFLICT (tenant_id,feature_key) DO NOTHING
            """, tenant, feature.key, feature.defaultEnabled);
        State current = jdbc.queryForObject("""
            SELECT enabled,revision FROM tenant_feature_flags WHERE tenant_id=? AND feature_key=? FOR UPDATE
            """, (rs, row) -> state(rs), tenant, feature.key);
        if (current.revision() != revision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This feature flag changed. Reload it and try again");
        }
        if (current.enabled() == enabled) return feature.item(current);

        State updated = jdbc.queryForObject("""
            UPDATE tenant_feature_flags SET enabled=?,revision=revision+1
            WHERE tenant_id=? AND feature_key=? RETURNING enabled,revision
            """, (rs, row) -> state(rs), enabled, tenant, feature.key);
        return feature.item(updated);
    }

    private static State state(ResultSet rs) throws SQLException {
        return new State(rs.getBoolean("enabled"), rs.getInt("revision"));
    }
}

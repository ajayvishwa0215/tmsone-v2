package com.tmsone.platform.iam;

import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/manual/{lang:en|ar|fr}")
public class ManualController {
    private final ManualGuidance guidance;
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final TenantFeatureFlags flags;
    private final Map<String,List<Chapter>> editions = new HashMap<>();
    private final Map<String,Map<String,Lesson>> lessons = new HashMap<>();
    private static final Pattern PART = Pattern.compile("<!--only:([a-z-]+)-->(.*?)<!--endonly-->", Pattern.DOTALL);
    private static final Pattern LINK = Pattern.compile("<a href=\"#([^\"]+)\">(.*?)</a>", Pattern.DOTALL);
    private static final CacheControl PRIVATE = CacheControl.noStore().cachePrivate();
    record Chapter(String id, String group, String title, String body) {}
    record Topic(String id, String group, String title) {}
    record Lesson(String id, int seconds, List<String> transcript) {}

    public ManualController(JdbcTemplate jdbc, TenantAccess access, TenantFeatureFlags flags, JsonMapper json) throws IOException {
        this.jdbc = jdbc;
        this.access = access;
        this.flags = flags;
        for (String lang : List.of("en","ar","fr")) {
            var bytes = new ClassPathResource("manual/" + lang + ".json").getContentAsByteArray();
            editions.put(lang, List.of(json.readValue(bytes, Chapter[].class)));
            var index = new ClassPathResource("manual/videos/" + lang + "/index.json");
            Map<String,Lesson> videos = new HashMap<>();
            for (var lesson : json.readValue(index.getContentAsByteArray(), Lesson[].class)) {
                videos.put(lesson.id(), lesson);
            }
            lessons.put(lang, Map.copyOf(videos));
        }
        guidance = new ManualGuidance(editions);
    }

    private record Scope(UUID tenant, UUID branch, UUID user, String stamp, Set<String> allowed) {
        String filter(String html) {
            var filtered = PART.matcher(html).replaceAll(m -> allowed.contains(m.group(1))
                ? java.util.regex.Matcher.quoteReplacement(m.group(2)) : "");
            return LINK.matcher(filtered).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(
                allowed.contains(m.group(1)) ? m.group() : m.group(2)));
        }
    }

    private Scope scope(CurrentUser user, HttpSession session) {
        String tenant = (String) session.getAttribute(AuthController.TENANT_SESSION_KEY);
        String branch = (String) session.getAttribute(AuthController.BRANCH_SESSION_KEY);
        Set<String> ids = new TreeSet<>(List.of("start","workspace-basics"));
        boolean platform = access.isPlatformAdmin(user);
        if (platform) ids.addAll(List.of("tenants","system-health","global-settings"));
        if (tenant == null || tenant.isBlank()) return new Scope(null,null,user.id(),user.username(),ids);
        UUID t = UUID.fromString(tenant);
        var grants = access.grantsFor(user,t);
        var p = grants.permissionKeys();
        String stamp = user.username() + " · " + jdbc.queryForObject("SELECT name FROM tenants WHERE id=?", String.class,t);
        if (p.contains("iam.view")) ids.addAll(List.of("branches","roles","tenant-users"));
        if (branch == null || branch.isBlank()) return new Scope(t,null,user.id(),stamp,ids);
        UUID b = UUID.fromString(branch);
        access.requireBranchAccess(user,t,b);
        var scope = new Scope(t,b,user.id(),stamp,ids);
        String actor = jdbc.query("""
            SELECT a.kind FROM digital_partner_accounts a JOIN tenant_memberships m
              ON m.tenant_id=a.tenant_id AND m.id=a.membership_id
             WHERE m.tenant_id=? AND m.user_id=? AND m.status='ACTIVE'
            """,rs -> rs.next()?rs.getString(1):"INTERNAL",t,user.id());
        if (p.contains("digital.view")) {
            ids.add("document-center");
            if (Set.of("INTERNAL","DRIVER").contains(actor)) ids.add("driver-workspace");
            if (Set.of("INTERNAL","CUSTOMER").contains(actor)) ids.add("customer-portal");
            if (Set.of("INTERNAL","CARRIER").contains(actor)) ids.add("carrier-network");
        }
        if (!"INTERNAL".equals(actor)) return scope;
        ids.add("notifications");
        boolean finance = p.contains("finance.view"), transport = p.contains("transport.view");
        if (transport) ids.addAll(List.of("orders","projects","loads","routes","trips","tracking","border-clearance","multimodal-journey"));
        if (finance) ids.addAll(List.of("customer-billing","proforma-invoices","settlements","costing","profitability","revenue-leakage","rates-contracts","accounting-mappings"));
        if (p.contains("analytics.view")) ids.add("reports");
        if (p.contains("fleet.view")) ids.addAll(List.of("vehicles-availability","drivers","compliance-safety","lifecycle-costs"));
        if (p.contains("fleet_care.view")) ids.addAll(List.of("workshop-maintenance","spare-parts","tyres","fuel"));
        if (p.contains("digital.configure")) {
            ids.add("document-designer");
            if (grants.canManageIam()) ids.add("partner-access");
        }
        var enabled = flags.enabledFeatures(t);
        if (p.contains("digital.view") && (transport || finance) && enabled.contains(Feature.DOCUMENT_INTAKE)) {
            ids.add("document-intake");
            if (finance) ids.add("carrier-invoice-audit");
        }
        if (p.contains("control_tower.view")) {
            ids.addAll(List.of("executive-dashboard","role-dashboard"));
            if (finance && enabled.contains(Feature.EXECUTIVE_DASHBOARD_REVENUE)) ids.add("dashboard-revenue");
            if (transport) {
                ids.addAll(List.of("live-operations","ai-forecasting"));
                if (enabled.contains(Feature.ASSISTANT)) ids.add("ask-dyna");
                if (enabled.contains(Feature.AGENTS)) ids.add("operations-agents");
            }
        }
        if (enabled.contains(Feature.TEAM_CHAT)) ids.add("team-chat");
        if (p.contains("settings.view")) ids.addAll(List.of("master-data","tax-categories","setup","number-series","feature-flags","notification-settings"));
        if (p.contains("audit.trail.view")) ids.add("audit-trail");
        if (p.contains("integrations.view")) {
            ids.add("integration-center");
            if (p.contains("integrations.configure")) ids.addAll(List.of("connector-setup","gps-maps"));
            if (finance && p.contains("integrations.dispatch")) ids.add("erp-retries");
        }
        return scope;
    }

    private Chapter chapter(String lang, String id, Scope s) {
        return editions.get(lang).stream().filter(c -> c.id.equals(id) && s.allowed.contains(id)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("[\\p{M}ـ]","")
            .replace('’','\'').toLowerCase(Locale.ROOT);
    }

    public record Question(String question, String workspace) {}

    @PostMapping("/guidance")
    public ResponseEntity<?> guidance(@PathVariable String lang, @AuthenticationPrincipal CurrentUser user,
            HttpSession session, @RequestBody Question input) {
        var s = scope(user,session);
        if (!s.allowed.contains("ask-dyna") || !("/api/v1/tenants/"+s.tenant+"/branches/"+s.branch+"/control-tower").equals(input.workspace))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (input.question == null || input.question.isBlank() || input.question.length()>300)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);

        var question = normalize(input.question).replaceAll("[^\\p{L}\\p{N}]+"," ").strip();
        var task = guidance.resolve(question);
        // Unknown and restricted tasks have identical responses, without disclosing titles.
        ManualGuidance.Guide guide = null;
        if (task != null && s.allowed.contains(task.chapter())) {
            var grants = access.grantsFor(user,s.tenant);
            boolean permitted = switch (task.permission()) {
                case "-" -> true;
                case "iam-manager" -> grants.canManageIam();
                default -> grants.permissionKeys().contains(task.permission());
            };
            if (permitted) {
                var c = chapter(lang,task.chapter(),s);
                guide = guidance.extract(task,c.title,s.filter(c.body));
            }
        }
        if (guide == null) return ResponseEntity.noContent().cacheControl(PRIVATE).build();
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'help.dyna.guidance','manual_chapter',?,jsonb_build_object('branchId',?::text,'language',?::text))
            """,s.tenant,s.user,guide.chapter(),s.branch,lang);
        return ResponseEntity.ok().cacheControl(PRIVATE).body(guide);
    }

    @GetMapping("/topics")
    public ResponseEntity<?> topics(@PathVariable String lang, @AuthenticationPrincipal CurrentUser user,
            HttpSession session, @RequestParam(defaultValue="") String q) {
        var s = scope(user,session);
        if (q.length()>160) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var terms = normalize(q.strip()).split("\\s+");
        var topics = editions.get(lang).stream().filter(c -> s.allowed.contains(c.id)).filter(c -> {
            if (q.isBlank()) return true;
            String text = normalize(c.group+" "+c.title+" "+s.filter(c.body).replaceAll("<[^>]+>"," "));
            return Arrays.stream(terms).allMatch(text::contains);
        }).map(c -> new Topic(c.id,c.group,c.title)).toList();
        return ResponseEntity.ok().cacheControl(PRIVATE).body(Map.of("topics",topics,"stamp",s.stamp,
            "context",s.user+"."+s.tenant+"."+s.branch+"."+session.getCreationTime()+"."+s.allowed.hashCode(),
            "idle",session.getMaxInactiveInterval()));
    }

    @GetMapping("/chapters/{id}")
    public ResponseEntity<?> read(@PathVariable String lang, @PathVariable String id, @AuthenticationPrincipal CurrentUser user, HttpSession session) {
        var s=scope(user,session);
        var c=chapter(lang,id,s);
        jdbc.update("""
            INSERT INTO audit_events(tenant_id,actor_user_id,event_key,entity_type,entity_id,detail)
            VALUES (?,?,'help.chapter.viewed','manual_chapter',?,jsonb_build_object('branchId',?::text,'language',?::text,'chapter',?::text))
            """,s.tenant,s.user,id,s.branch,lang,id);
        return ResponseEntity.ok().cacheControl(PRIVATE).body(Map.of("html",s.filter(c.body),"stamp",s.stamp,
            "video", lessons.get(lang).get(id)));
    }

    // Recheck chapter access on every media request, including seeks. A Resource lets
    // Spring serve byte ranges without buffering a whole movie in the Java heap.
    @GetMapping("/videos/{id}")
    public ResponseEntity<ClassPathResource> video(@PathVariable String lang, @PathVariable String id,
            @AuthenticationPrincipal CurrentUser user, HttpSession session) {
        var c = chapter(lang, id, scope(user, session));
        var media = new ClassPathResource("manual/videos/" + lang + "/" + c.id() + ".mp4");
        if (!lessons.get(lang).containsKey(c.id()) || !media.exists())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().cacheControl(PRIVATE)
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .contentType(MediaType.valueOf("video/mp4")).body(media);
    }

    @GetMapping("/images/{id}/{file}")
    public ResponseEntity<ClassPathResource> image(@PathVariable String lang, @PathVariable String id, @PathVariable String file,
            @AuthenticationPrincipal CurrentUser user, HttpSession session) {
        var s=scope(user,session);
        if (!file.matches("[a-z0-9-]+\\.(jpg|png)") ||
            !s.filter(chapter(lang,id,s).body).contains("src=\"/api/v1/manual/"+lang+"/images/"+id+"/"+file+"\""))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().cacheControl(PRIVATE).contentType(file.endsWith(".jpg")?MediaType.IMAGE_JPEG:MediaType.IMAGE_PNG)
            .body(new ClassPathResource("manual/screens/"+(lang.equals("en")?"":lang+"/")+file));
    }
}

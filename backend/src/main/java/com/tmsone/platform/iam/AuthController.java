package com.tmsone.platform.iam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    static final String TENANT_SESSION_KEY = "tmsone.tenantId";
    static final String BRANCH_SESSION_KEY = "tmsone.branchId";
    private static final String PENDING_LOGIN = "tmsone.pendingSignIn";
    private static final long CONFIRMATION_LIFETIME = Duration.ofMinutes(5).toMillis();
    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository contextRepository;
    private final JdbcTemplate jdbc;
    private final TenantAccess access;
    private final LoginThrottle throttle;
    private final LoginSecurityPolicy policies;
    private final AuthenticationAudit audit;
    private final ActiveAccountSessions sessions;
    private final AccountPasswordChanges passwordChanges;
    private final CsrfTokenRepository csrfRepository;
    private final String sessionCookieName;
    private final boolean secureCookies;

    public AuthController(AuthenticationManager authenticationManager, SecurityContextRepository contextRepository, JdbcTemplate jdbc,
                          TenantAccess access, LoginThrottle throttle, LoginSecurityPolicy policies,
                          AuthenticationAudit audit, ActiveAccountSessions sessions, AccountPasswordChanges passwordChanges,
                          CsrfTokenRepository csrfRepository,
                          @Value("${server.servlet.session.cookie.name:SESSION}") String sessionCookieName,
                          @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookies) {
        this.authenticationManager = authenticationManager;
        this.contextRepository = contextRepository;
        this.jdbc = jdbc;
        this.access = access;
        this.throttle = throttle;
        this.policies = policies;
        this.audit = audit;
        this.sessions = sessions;
        this.passwordChanges = passwordChanges;
        this.csrfRepository = csrfRepository;
        this.sessionCookieName = sessionCookieName;
        this.secureCookies = secureCookies;
    }

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken csrf) { return Map.of("token", csrf.getToken()); }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        String username = body.username().trim();
        var policy = policies.forLogin(username);
        long retryAfter = throttle.reserve(username, request.getRemoteAddr(), policy);
        if (retryAfter > 0) {
            audit.signIn(policy.accountId(), "iam.login.throttled", "DENIED");
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Try again shortly.");
        }
        try {
            if (body.password().getBytes(StandardCharsets.UTF_8).length > 72) {
                throw new BadCredentialsException("Invalid password length");
            }
            Authentication authenticated = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(username, body.password()));
            throttle.authenticated(username, policy);
            CurrentUser user = ((CurrentUser) authenticated.getPrincipal()).sessionPrincipal();
            var currentPolicy = policies.forSession(user.id());
            if (!currentPolicy.allows(user)) throw new BadCredentialsException("Account changed during sign-in");
            if (currentPolicy.expiredPassword()) {
                audit.signIn(user.id(), "iam.login.password_expired", "DENIED");
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your password has expired. Ask your administrator for a recovery code, then reset your password.");
            }
            return startSignIn(user, currentPolicy, Boolean.TRUE.equals(body.rememberMe()), "iam.login.succeeded", request, response);
        } catch (BadCredentialsException | AccountStatusException ex) {
            audit.signIn(policy.accountId(), "iam.login.denied", "DENIED");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
    }

    Map<String, Object> startSignIn(CurrentUser user, LoginSecurityPolicy.Effective policy, boolean remember, String event,
            HttpServletRequest request, HttpServletResponse response) {
        HttpSession browser = request.getSession(false);
        if (browser != null) browser.removeAttribute(PENDING_LOGIN);
        return establishSession(user, policy, remember, event, null, System.currentTimeMillis() + CONFIRMATION_LIFETIME,
            request, response);
    }

    @PostMapping("/login/confirm")
    public Map<String, Object> confirm(@RequestBody(required = false) LoginConfirmation body,
                                      HttpServletRequest request, HttpServletResponse response) {
        HttpSession browser = request.getSession(false);
        PendingSignIn pending = pending(browser, body == null ? null : body.confirmationId());
        if (pending == null) throw confirmationExpired();
        browser.removeAttribute(PENDING_LOGIN);
        var policy = policies.forSession(pending.user().id());
        if (pending.expired() || !policy.allows(pending.user()) || policy.expiredPassword()) throw confirmationExpired();
        return establishSession(pending.user(), policy, pending.remember(), pending.event(), pending.activeLease(),
            pending.expiresAt(), request, response);
    }

    @PostMapping("/login/cancel")
    public Map<String, String> cancel(@RequestBody(required = false) LoginConfirmation body, HttpServletRequest request) {
        HttpSession browser = request.getSession(false);
        if (pending(browser, body == null ? null : body.confirmationId()) != null) browser.removeAttribute(PENDING_LOGIN);
        return Map.of("status", "cancelled");
    }

    private Map<String, Object> establishSession(CurrentUser user, LoginSecurityPolicy.Effective policy, boolean remember,
            String event, UUID confirmedLease, long confirmationExpiresAt, HttpServletRequest request, HttpServletResponse response) {
        var profile = workspaceProfile(user, null);
        HttpSession previousSession = request.getSession(false);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var previousUser = authentication != null && authentication.getPrincipal() instanceof CurrentUser signedIn ? signedIn : null;
        UUID previousLease = ActiveAccountSessions.lease(previousSession);
        UUID browserLease = previousUser != null && previousUser.id().equals(user.id()) ? previousLease : null;
        long now = System.currentTimeMillis();
        UUID lease;
        try {
            lease = sessions.start(user, profile.tenantId(), browserLease, confirmedLease, policy.sessionMinutes(),
                now, remember ? RememberedSession.deadline(now) : Long.MAX_VALUE);
        } catch (ActiveAccountSessions.DuplicateLogin duplicate) {
            var pending = new PendingSignIn(UUID.randomUUID(), user, remember, event, duplicate.activeLease(), confirmationExpiresAt);
            request.getSession(true).setAttribute(PENDING_LOGIN, pending);
            duplicate.getBody().setProperty("confirmationId", pending.id());
            throw duplicate;
        }
        HttpSession session = null;
        try {
            if (previousSession != null) previousSession.invalidate();
            if (previousUser != null && !user.id().equals(previousUser.id())) sessions.release(previousUser.id(), previousLease);
            session = request.getSession(true);
            session.setAttribute(ActiveAccountSessions.LEASE_KEY, lease);
            applyProfile(user, session, profile);
            AccountSessionPolicyFilter.refresh(session, policy.sessionMinutes(), now);
            if (remember) RememberedSession.remember(request, session, now);
            audit.signIn(user.id(), event, "SUCCESS");
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
            SecurityContextHolder.setContext(context);
            contextRepository.saveContext(context, request, response);
            csrfRepository.saveToken(null, request, response);
            return sessionResponse(profile, session);
        } catch (RuntimeException failed) {
            if (session != null) session.invalidate();
            SecurityContextHolder.clearContext();
            sessions.release(user.id(), lease);
            throw failed;
        }
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication authentication, HttpServletRequest request) {
        var user = (CurrentUser) authentication.getPrincipal();
        var session = request.getSession(true);
        var profile = workspaceProfile(user, session);
        applyProfile(user, session, profile);
        return sessionResponse(profile, session);
    }

    private static Map<String, Object> sessionResponse(WorkspaceProfile profile, HttpSession session) {
        var response = new LinkedHashMap<>(profile.values());
        response.put("signedInAt", session.getCreationTime());
        return response;
    }

    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody PasswordChange body,
                               HttpServletRequest request, HttpServletResponse response) {
        var policy = policies.forSession(user.id());
        if (!policy.allows(user) || policy.expiredPassword()) throw AccountPasswordChanges.inactiveSession();
        long retryAfter = throttle.reservePasswordChange(user.username(), request.getRemoteAddr(), policy);
        if (retryAfter > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
            throw AccountPasswordChanges.error(HttpStatus.TOO_MANY_REQUESTS, "PASSWORD_CHANGE_THROTTLED",
                "Too many attempts to change your password. Try again later.");
        }
        HttpSession session = request.getSession(false);
        passwordChanges.change(user, ActiveAccountSessions.lease(session), body.currentPassword(), body.newPassword(), policy);
        clearBrowserSignIn(session, request, response);
    }

    @PostMapping("/logout")
    public Map<String, String> logout(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            sessions.release(((CurrentUser) authentication.getPrincipal()).id(), ActiveAccountSessions.lease(session));
        }
        clearBrowserSignIn(session, request, response);
        return Map.of("status", "signed out");
    }

    private void clearBrowserSignIn(HttpSession session, HttpServletRequest request, HttpServletResponse response) {
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        csrfRepository.saveToken(null, request, response);
        // Clear the client cookie even when the session repository has already revoked the session.
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(sessionCookieName, "")
            .path("/").maxAge(Duration.ZERO).httpOnly(true).secure(secureCookies || request.isSecure())
            .sameSite("Lax").build().toString());
    }

    private WorkspaceProfile workspaceProfile(CurrentUser user, HttpSession session) {
        boolean platformAdmin = access.isPlatformAdmin(user);
        List<Map<String, Object>> tenants = jdbc.query("""
            SELECT t.id, t.code, t.name, t.name_ar, t.currency, t.country_code, t.date_format, t.default_locale, t.status,
                   COALESCE(g.name, '') AS group_name, COALESCE(b.emirate, '') AS emirate
            FROM tenants t
            LEFT JOIN tenant_groups g ON g.id=t.group_id
            LEFT JOIN LATERAL (SELECT emirate FROM branches WHERE tenant_id=t.id AND active ORDER BY code LIMIT 1) b ON ?
            WHERE t.status = 'ACTIVE' AND
              (? = true OR EXISTS (SELECT 1 FROM tenant_memberships m WHERE m.tenant_id = t.id AND m.user_id = ? AND m.status = 'ACTIVE'))
            """ + TenantsController.CREATION_ORDER, (rs, row) -> Map.<String, Object>ofEntries(
                Map.entry("id", rs.getObject("id", UUID.class).toString()),
                Map.entry("code", rs.getString("code")),
                Map.entry("name", rs.getString("name")),
                Map.entry("nameAr", rs.getString("name_ar") == null ? "" : rs.getString("name_ar")),
                Map.entry("group", rs.getString("group_name")),
                Map.entry("status", rs.getString("status")),
                Map.entry("emirate", rs.getString("emirate")),
                Map.entry("currency", rs.getString("currency")),
                Map.entry("dateFormat", rs.getString("date_format")),
                Map.entry("countryCode", rs.getString("country_code").strip()),
                Map.entry("locale", rs.getString("default_locale"))), platformAdmin, platformAdmin, user.id());
        if (tenants.isEmpty() && !platformAdmin) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account has no active tenant membership");
        }
        Object selected = session == null ? null : session.getAttribute(TENANT_SESSION_KEY);
        Object preferred = selected != null ? selected : jdbc.query("""
            SELECT last_tenant_id::text FROM user_workspace_preferences WHERE user_id=?
            """, rs -> rs.next() ? rs.getString(1) : null, user.id());
        String activeTenantId = tenants.stream().map(tenant -> tenant.get("id").toString())
            .filter(id -> id.equals(preferred)).findFirst()
            .orElseGet(() -> tenants.isEmpty() ? "" : tenants.getFirst().get("id").toString());
        UUID tenantId = activeTenantId.isEmpty() ? null : UUID.fromString(activeTenantId);
        TenantAccess.Grants grants = tenantId == null ? new TenantAccess.Grants(List.of(), false) : access.grantsFor(user, tenantId);
        List<TenantAccess.Branch> branches = tenantId == null ? List.of() : access.branchesFor(user, tenantId);
        Object previousBranch = activeTenantId.equals(selected) ? session.getAttribute(BRANCH_SESSION_KEY) : null;
        String activeBranchId = branches.stream().map(branch -> branch.id().toString())
            .filter(id -> id.equals(previousBranch)).findFirst()
            .orElseGet(() -> branches.isEmpty() ? "" : branches.getFirst().id().toString());
        String displayName = jdbc.queryForObject("SELECT display_name FROM app_users WHERE id = ?", String.class, user.id());
        var values = Map.<String, Object>of("id", user.id().toString(), "username", user.username(), "displayName", displayName,
            "platformAdmin", platformAdmin, "tenants", tenants, "activeTenantId", activeTenantId,
            "permissions", grants.permissionKeys(), "canManageIam", grants.canManageIam(), "branches", branches,
            "activeBranchId", activeBranchId);
        return new WorkspaceProfile(tenantId, activeBranchId, selected == null && tenantId != null && !activeTenantId.equals(preferred), values);
    }

    private void applyProfile(CurrentUser user, HttpSession session, WorkspaceProfile profile) {
        if (profile.saveInitialTenant()) {
            jdbc.update("""
                INSERT INTO user_workspace_preferences(user_id,last_tenant_id) VALUES (?,?)
                ON CONFLICT (user_id) DO NOTHING
                """, user.id(), profile.tenantId());
        }
        session.setAttribute(TENANT_SESSION_KEY, profile.tenantId() == null ? "" : profile.tenantId().toString());
        session.setAttribute(BRANCH_SESSION_KEY, profile.branchId());
    }

    private static PendingSignIn pending(HttpSession browser, UUID id) {
        return browser != null && browser.getAttribute(PENDING_LOGIN) instanceof PendingSignIn draft
            && draft.id().equals(id) ? draft : null;
    }

    private static ResponseStatusException confirmationExpired() {
        return ActiveAccountSessions.problem(ActiveAccountSessions.EXPIRED, "This sign-in confirmation has expired. Sign in again.");
    }

    public record LoginRequest(@NotBlank @Size(max = 120) String username, @NotBlank @Size(max = 72) String password,
                               Boolean rememberMe) { }

    public record LoginConfirmation(UUID confirmationId) { }

    public record PasswordChange(@NotBlank @Size(max = PasswordPolicyService.MAXIMUM_BYTES) String currentPassword,
                                 @NotBlank @Size(max = PasswordPolicyService.MAXIMUM_BYTES) String newPassword) { }

    private record WorkspaceProfile(UUID tenantId, String branchId, boolean saveInitialTenant, Map<String, Object> values) { }

    private record PendingSignIn(UUID id, CurrentUser user, boolean remember, String event, UUID activeLease,
                                 long expiresAt) implements Serializable {
        boolean expired() { return System.currentTimeMillis() >= expiresAt; }
    }
}

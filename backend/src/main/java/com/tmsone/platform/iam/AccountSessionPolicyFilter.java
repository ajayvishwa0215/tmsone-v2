package com.tmsone.platform.iam;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.server.PathContainer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** Applies the account's current policy even when it changed after sign-in. */
public final class AccountSessionPolicyFilter extends OncePerRequestFilter {
    private static final String LAST_ACTIVE = "tmsone.lastActiveEpoch";
    private final LoginSecurityPolicy policies;
    private final ActiveAccountSessions sessions;
    private final HandlerExceptionResolver errors;

    public AccountSessionPolicyFilter(LoginSecurityPolicy policies, ActiveAccountSessions sessions,
                                      HandlerExceptionResolver errors) {
        this.policies = policies;
        this.sessions = sessions;
        this.errors = errors;
    }

    static void refresh(HttpSession session, int idleMinutes, long now) {
        int idleSeconds = idleMinutes * 60;
        if (session.getMaxInactiveInterval() != idleSeconds) session.setMaxInactiveInterval(idleSeconds);
        session.setAttribute(LAST_ACTIVE, now);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            HttpSession session = request.getSession(false);
            if (session != null) {
                var policy = policies.forSession(user.id());
                long now = System.currentTimeMillis();
                Object last = session.getAttribute(LAST_ACTIVE);
                boolean idleExpired = last instanceof Long timestamp
                    && now - timestamp >= policy.sessionMinutes() * 60_000L;
                if (!policy.allows(user) || policy.expiredPassword() || idleExpired || RememberedSession.expired(session, now)) {
                    sessions.release(user.id(), ActiveAccountSessions.lease(session));
                    invalidate(session);
                } else {
                    ActiveAccountSessions.Lease active;
                    try {
                        active = ActiveAccountSessions.lease(session) == null
                            ? sessions.adopt(user, session, policy.sessionMinutes(), now)
                            : sessions.refresh(user, session, policy.sessionMinutes(), now);
                    } catch (ResponseStatusException denied) {
                        invalidate(session);
                        resolve(request, response, denied);
                        return;
                    }
                    if (active == null) {
                        invalidate(session);
                    } else {
                        UUID tenant = active.tenantId();
                        if (tenant != null && !tenant.equals(ActiveAccountSessions.selectedTenant(session))) {
                            session.setAttribute(AuthController.TENANT_SESSION_KEY, tenant.toString());
                            session.removeAttribute(AuthController.BRANCH_SESSION_KEY);
                        }
                        refresh(session, policy.sessionMinutes(), now);
                        try {
                            checkTenantPath(request, user, tenant);
                        } catch (ResponseStatusException denied) {
                            resolve(request, response, denied);
                            return;
                        }
                    }
                }
            }
        }
        chain.doFilter(request, response);
    }

    private void checkTenantPath(HttpServletRequest request, CurrentUser user, UUID leasedTenant) {
        var path = ServletRequestPathUtils.parseAndCache(request).pathWithinApplication().elements().stream()
            .filter(PathContainer.PathSegment.class::isInstance).map(PathContainer.PathSegment.class::cast)
            .map(PathContainer.PathSegment::valueToMatch).toList();
        if (path.size() < 4 || !"api".equals(path.get(0)) || !"v1".equals(path.get(1)) || !"tenants".equals(path.get(2))) return;
        if (path.size() == 5 && "select".equals(path.get(4)) && "POST".equals(request.getMethod())) return;
        UUID tenant;
        try {
            tenant = UUID.fromString(path.get(3));
        } catch (IllegalArgumentException invalidPath) {
            return; // Let Spring MVC handle UUID conversion for the mapped endpoint.
        }
        sessions.requireSeatForTenant(user, leasedTenant, tenant);
    }

    private static void invalidate(HttpSession session) {
        session.invalidate();
        SecurityContextHolder.clearContext();
    }

    private void resolve(HttpServletRequest request, HttpServletResponse response, ResponseStatusException denied) {
        if (errors.resolveException(request, response, null, denied) == null) {
            response.setStatus(denied.getStatusCode().value());
        }
    }
}

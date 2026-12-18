package com.tmsone.platform.database;

import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.iam.TenantAccess;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** Called after the security chain has authenticated the request. */
public final class BranchDatabaseScopeFilter extends OncePerRequestFilter {
    private static final String UUID_PATH = "([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})";
    private static final Pattern BRANCH = Pattern.compile(
        "^/api/v1/tenants/" + UUID_PATH + "/branches/" + UUID_PATH + "(?:/.*)?$");
    private final TenantAccess access;
    private final HandlerExceptionResolver errors;

    public BranchDatabaseScopeFilter(TenantAccess access, HandlerExceptionResolver errors) {
        this.access = access;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        var match = BRANCH.matcher(path);
        if (!match.matches()) {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if ((path.equals("/api/v1/tenants") || path.startsWith("/api/v1/tenants/"))
                    && authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
                try (DatabaseScope.Binding context = DatabaseScope.bindAudit(auditContext(user, request))) {
                    chain.doFilter(request, response);
                }
            } else {
                chain.doFilter(request, response);
            }
            return;
        }
        UUID tenant = UUID.fromString(match.group(1));
        UUID branch = UUID.fromString(match.group(2));
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof CurrentUser user)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        try {
            access.requireBranchAccess(user, tenant, branch);
        } catch (ResponseStatusException denied) {
            if (errors.resolveException(request, response, null, denied) == null) {
                response.setStatus(denied.getStatusCode().value());
            }
            return;
        }
        try (DatabaseScope.Binding binding = DatabaseScope.bind(new DatabaseScope.Branch(tenant, branch));
             DatabaseScope.Binding context = DatabaseScope.bindAudit(auditContext(user,request))) {
            chain.doFilter(request, response);
        }
    }

    private static DatabaseScope.AuditContext auditContext(CurrentUser user,HttpServletRequest request) {
        String header=request.getHeader("User-Agent");
        if (header==null || header.isBlank()) return new DatabaseScope.AuditContext(user.id(),"","");
        String ua=header.substring(0,Math.min(header.length(),512)).toLowerCase(Locale.ROOT);
        String browser=ua.contains("edg")?"Edge"
            : ua.contains("firefox")||ua.contains("fxios")?"Firefox"
            : ua.contains("chrome")||ua.contains("crios")?"Chrome"
            : ua.contains("safari")?"Safari":"";
        String platform=ua.contains("android")?"Android"
            : ua.contains("iphone")||ua.contains("ipad")?"iOS"
            : ua.contains("windows")?"Windows"
            : ua.contains("macintosh")?"macOS"
            : ua.contains("linux")?"Linux":"";
        return new DatabaseScope.AuditContext(user.id(),browser,platform);
    }
}

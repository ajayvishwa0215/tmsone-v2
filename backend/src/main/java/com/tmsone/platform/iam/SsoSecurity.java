package com.tmsone.platform.iam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.server.ResponseStatusException;

@Configuration(proxyBeanMethods = false)
class SsoSecurity {
    private final SsoSettings settings;
    private final AuthController auth;
    private final LoginSecurityPolicy policies;
    private final AuthenticationAudit audit;
    private final JdbcTemplate jdbc;

    SsoSecurity(SsoSettings settings, AuthController auth, LoginSecurityPolicy policies, AuthenticationAudit audit,
                JdbcTemplate jdbc) {
        this.settings = settings;
        this.auth = auth;
        this.policies = policies;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    @Bean
    @Order(1)
    SecurityFilterChain ssoSecurityFilterChain(HttpSecurity http) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        http.securityMatcher(new OrRequestMatcher(paths.matcher(HttpMethod.GET, SsoSettings.START),
                paths.matcher(HttpMethod.GET, SsoSettings.CALLBACK)))
            .requestCache(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
            .authorizeHttpRequests(requests -> requests.anyRequest().denyAll())
            .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint((request, response, error) ->
                redirect(response, "/?sso=failed")));
        var provider = settings.provider();
        if (provider != null) configureLogin(http, provider);
        return http.build();
    }

    private void configureLogin(HttpSecurity http, SsoSettings.Provider provider) throws Exception {
        var oidcUsers = new OidcUserService();
        oidcUsers.setRetrieveUserInfo(request -> false);
        AuthenticationFailureHandler failure = (request, response, error) -> denied(response);
        http.oauth2Login(login -> login
            .loginPage("/")
            .clientRegistrationRepository(new SsoClientRegistration(provider))
            .authorizedClientRepository(new DiscardAuthorisedClient())
            .authorizationEndpoint(endpoint -> endpoint.baseUri(SsoSettings.START_BASE))
            .redirectionEndpoint(endpoint -> endpoint.baseUri(SsoSettings.CALLBACK))
            .userInfoEndpoint(userInfo -> userInfo.oidcUserService(oidcUsers))
            .successHandler((request, response, authentication) -> complete(provider, request, response, authentication))
            .failureHandler(failure)
            .withObjectPostProcessor(new ObjectPostProcessor<OAuth2AuthorizationRequestRedirectFilter>() {
                @Override
                public <O extends OAuth2AuthorizationRequestRedirectFilter> O postProcess(O filter) {
                    filter.setAuthenticationFailureHandler(failure);
                    return filter;
                }
            }));
    }

    private void complete(SsoSettings.Provider provider, HttpServletRequest request, HttpServletResponse response,
                          Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof OidcUser oidc) || oidc.getIssuer() == null
                || !provider.issuer().toString().equals(oidc.getIssuer().toString()) || oidc.getSubject() == null) {
            denied(response);
            return;
        }
        var link = provider.findLink(oidc.getSubject(), oidc.getIdToken().getClaims().get("tid"), oidc.getIdToken().getClaims().get("oid"));
        var user = link == null ? null : account(link);
        if (user == null) {
            denied(response);
            return;
        }
        var policy = policies.forSession(user.id());
        if (!policy.allows(user) || policy.expiredPassword()) {
            denied(response);
            return;
        }
        try {
            auth.startSignIn(user, policy, false, "iam.sso.succeeded", request, response);
            redirect(response, "/");
        } catch (ActiveAccountSessions.DuplicateLogin duplicate) {
            SecurityContextHolder.clearContext();
            redirect(response, "/?sso=confirm-session&confirmationId=" + duplicate.confirmationId());
        } catch (ResponseStatusException denied) {
            var properties = denied.getBody().getProperties();
            if (properties != null && ActiveAccountSessions.FULL.equals(properties.get("code"))) {
                SecurityContextHolder.clearContext();
                redirect(response, "/?sso=tenant-limit");
            } else denied(response);
        }
    }

    private CurrentUser account(SsoSettings.Link link) {
        return jdbc.query("""
            SELECT u.id, u.username, u.display_name, u.status, u.auth_revision
            FROM app_users u
            JOIN tenant_memberships m ON m.user_id=u.id AND m.status='ACTIVE'
            JOIN tenants t ON t.id=m.tenant_id AND t.code=upper(?) AND t.status='ACTIVE'
            WHERE u.username_normalized=lower(?) AND u.status='ACTIVE' AND NOT u.is_platform_admin
            """, rs -> rs.next() ? new CurrentUser(rs.getObject("id", UUID.class), rs.getString("username"),
                rs.getString("display_name"), null, false, rs.getString("status"), rs.getLong("auth_revision")) : null,
            link.tenantCode(), link.username());
    }

    private void denied(HttpServletResponse response) {
        SecurityContextHolder.clearContext();
        audit.signIn(null, "iam.sso.denied", "DENIED");
        redirect(response, "/?sso=failed");
    }

    private static void redirect(HttpServletResponse response, String location) {
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Location", location);
    }

    private static class DiscardAuthorisedClient implements OAuth2AuthorizedClientRepository {
        @Override public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String id, Authentication principal,
                HttpServletRequest request) { return null; }
        @Override public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) { }
        @Override public void removeAuthorizedClient(String id, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) { }
    }
}

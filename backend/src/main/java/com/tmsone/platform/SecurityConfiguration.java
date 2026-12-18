package com.tmsone.platform;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import com.tmsone.platform.database.BranchDatabaseScopeFilter;
import com.tmsone.platform.iam.AccountSessionPolicyFilter;
import com.tmsone.platform.iam.ActiveAccountSessions;
import com.tmsone.platform.iam.LoginSecurityPolicy;
import com.tmsone.platform.iam.TenantAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, CookieCsrfTokenRepository csrfRepository, TenantAccess access,
            LoginSecurityPolicy policies, ActiveAccountSessions sessions,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors) throws Exception {
        return http
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfRepository)
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/api/v1/system/branding", "/api/v1/system/branding/logo",
                    "/api/v1/system/branding/icon").permitAll()
                .requestMatchers("/api/v1/system/health", "/actuator/health", "/actuator/health/**", "/api/v1/auth/csrf",
                    "/api/v1/auth/login", "/api/v1/auth/login/confirm", "/api/v1/auth/login/cancel",
                    "/api/v1/auth/recovery/reset", "/api/v1/auth/sso/status").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(new HttpStatusEntryPoint(org.springframework.http.HttpStatus.UNAUTHORIZED)))
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .securityContext(context -> context.securityContextRepository(securityContextRepository()))
            .addFilterBefore(new AccountSessionPolicyFilter(policies, sessions, errors), AuthorizationFilter.class)
            .addFilterAfter(new BranchDatabaseScopeFilter(access, errors), AuthorizationFilter.class)
            .logout(logout -> logout.disable())
            .build();
    }

    @Bean
    CookieCsrfTokenRepository csrfRepository(@Value("${tmsone.security.csrf-cookie-name:XSRF-TOKEN}") String name,
                                             @Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        CookieCsrfTokenRepository repository = new CookieCsrfTokenRepository();
        repository.setCookieName(name);
        repository.setCookieCustomizer(cookie -> {
            cookie.sameSite("Lax");
            if (secure) cookie.secure(true);
        });
        return repository;
    }

    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception { return configuration.getAuthenticationManager(); }
    @Bean SecurityContextRepository securityContextRepository() { return new HttpSessionSecurityContextRepository(); }
}

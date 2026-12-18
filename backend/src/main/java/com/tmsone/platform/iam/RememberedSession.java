package com.tmsone.platform.iam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.web.http.DefaultCookieSerializer;

@Configuration(proxyBeanMethods = false)
class RememberedSession {
    private static final String REMEMBER_UNTIL = "tmsone.rememberedSessionExpiresAt";
    private static final Duration MAX_LIFETIME = Duration.ofDays(14);

    static void remember(HttpServletRequest request, HttpSession session, long now) {
        request.setAttribute(REMEMBER_UNTIL, true);
        session.setAttribute(REMEMBER_UNTIL, deadline(now));
    }

    static boolean expired(HttpSession session, long now) {
        return now >= deadline(session);
    }

    static long deadline(long now) { return now + MAX_LIFETIME.toMillis(); }

    static long deadline(HttpSession session) {
        return session.getAttribute(REMEMBER_UNTIL) instanceof Long expiresAt ? expiresAt : Long.MAX_VALUE;
    }

    @Bean
    DefaultCookieSerializer sessionCookieSerializer(
            @Value("${server.servlet.session.cookie.name:SESSION}") String name,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        var serializer = new DefaultCookieSerializer() {
            @Override
            public void writeCookieValue(CookieValue cookie) {
                if (cookie.getCookieMaxAge() < 0 && Boolean.TRUE.equals(cookie.getRequest().getAttribute(REMEMBER_UNTIL))) {
                    cookie.setCookieMaxAge((int) MAX_LIFETIME.toSeconds());
                }
                super.writeCookieValue(cookie);
            }
        };
        serializer.setCookieName(name);
        serializer.setCookiePath("/");
        serializer.setUseHttpOnlyCookie(true);
        serializer.setSameSite("Lax");
        if (secure) serializer.setUseSecureCookie(true);
        return serializer;
    }
}

package com.tmsone.platform.iam;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
class SsoSettings {
    static final String REGISTRATION = "organisation";
    static final String START_BASE = "/api/v1/auth/sso/start";
    static final String START = START_BASE + "/" + REGISTRATION;
    static final String CALLBACK = "/api/v1/auth/sso/callback/" + REGISTRATION;
    private static final String UUID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern OBJECT_ID = Pattern.compile(UUID);
    private static final Pattern ENTRA_ISSUER_PATH = Pattern.compile("/(" + UUID + ")/v2\\.0");

    private final Provider provider;

    SsoSettings(@Value("${TMSONE_SSO_ENABLED:${tmsone.sso.enabled:false}}") boolean enabled,
            @Value("${TMSONE_SSO_PROVIDER_NAME:${tmsone.sso.provider-name:Single sign-on}}") String name,
            @Value("${TMSONE_SSO_ISSUER_URI:${tmsone.sso.issuer-uri:}}") String issuer,
            @Value("${TMSONE_SSO_CLIENT_ID:${tmsone.sso.client-id:}}") String clientId,
            @Value("${TMSONE_SSO_CLIENT_SECRET:${tmsone.sso.client-secret:}}") String clientSecret,
            @Value("${TMSONE_SSO_REDIRECT_URI:${tmsone.sso.redirect-uri:}}") String redirectUri,
            @Value("${TMSONE_SSO_SUBJECT_LINKS:${tmsone.sso.subject-links:[]}}") String subjectLinks,
            @Value("${TMSONE_SSO_CLIENT_AUTHENTICATION_METHOD:${tmsone.sso.client-authentication-method:client_secret_post}}") String method) {
        this.provider = enabled ? configure(name, issuer, clientId, clientSecret, redirectUri, subjectLinks, method) : null;
    }

    Provider provider() { return provider; }

    private static Provider configure(String name, String issuer, String clientId, String clientSecret, String redirectUri,
            String subjectLinks, String method) {
        try {
            URI redirect = httpsUri(redirectUri);
            URI providerIssuer = httpsUri(issuer);
            if (!CALLBACK.equals(redirect.getRawPath()) || name.isBlank() || name.length() > 100
                    || clientId.isBlank() || clientSecret.isBlank()
                    || !("client_secret_post".equals(method) || "client_secret_basic".equals(method))) {
                throw new IllegalArgumentException("Invalid SSO settings");
            }
            var mapper = JsonMapper.builder().build();
            List<Link> links = mapper.readValue(subjectLinks, new TypeReference<List<Link>>() { });
            Map<String, Link> byIdentity = new LinkedHashMap<>();
            String entraTenantId = entraTenantId(providerIssuer);
            for (Link link : links) {
                if (link == null || !valid(link.username(), 120) || !valid(link.tenantCode(), 80)) {
                    throw new IllegalArgumentException("Invalid SSO subject links");
                }
                String identity = link.identityKey(entraTenantId != null);
                if (byIdentity.putIfAbsent(identity, link) != null) throw new IllegalArgumentException("Duplicate SSO account link");
            }
            if (byIdentity.isEmpty()) throw new IllegalArgumentException("No SSO subject links");
            return new Provider(name, providerIssuer, clientId, clientSecret, redirect, method, entraTenantId, Map.copyOf(byIdentity));
        } catch (RuntimeException invalid) {
            LoggerFactory.getLogger(SsoSettings.class).warn("Single sign-on is disabled because its deployment settings are incomplete or invalid");
            return null;
        }
    }

    static URI httpsUri(String value) {
        URI uri = URI.create(value);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getFragment() != null || uri.getQuery() != null) {
            throw new IllegalArgumentException("An absolute HTTPS URL is required");
        }
        return uri;
    }

    private static boolean valid(String value, int length) {
        return value != null && !value.isBlank() && value.length() <= length && value.equals(value.strip());
    }

    private static String entraTenantId(URI issuer) {
        if (!"login.microsoftonline.com".equalsIgnoreCase(issuer.getHost()) || issuer.getPort() != -1) return null;
        var match = ENTRA_ISSUER_PATH.matcher(issuer.getPath());
        return match.matches() ? match.group(1).toLowerCase(Locale.ROOT) : null;
    }

    record Link(String subject, String objectId, String username, String tenantCode) {
        String identityKey(boolean entra) {
            if (objectId == null && valid(subject, 255)) return "sub:" + subject;
            if (subject == null && entra && objectId != null && OBJECT_ID.matcher(objectId).matches()) {
                return "oid:" + objectId.toLowerCase(Locale.ROOT);
            }
            throw new IllegalArgumentException("Invalid SSO subject or Entra object ID");
        }
    }

    record Provider(String name, URI issuer, String clientId, String clientSecret, URI redirect, String method,
                    String entraTenantId, Map<String, Link> links) {
        Link findLink(String subject, Object tenantClaim, Object objectClaim) {
            var subjectLink = links.get("sub:" + subject);
            if (entraTenantId == null) return subjectLink;
            if (!(tenantClaim instanceof String tenant) || !entraTenantId.equalsIgnoreCase(tenant)) return null;
            if (!(objectClaim instanceof String objectId) || !OBJECT_ID.matcher(objectId).matches()) return subjectLink;
            var objectLink = links.get("oid:" + objectId.toLowerCase(Locale.ROOT));
            if (objectLink == null) return subjectLink;
            return subjectLink == null || subjectLink.username().equals(objectLink.username())
                && subjectLink.tenantCode().equals(objectLink.tenantCode()) ? objectLink : null;
        }
        @Override public String toString() { return "Configured OIDC provider"; }
    }
}

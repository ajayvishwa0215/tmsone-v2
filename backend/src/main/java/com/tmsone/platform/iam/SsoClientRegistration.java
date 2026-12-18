package com.tmsone.platform.iam;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Discovers the deployment's trusted provider only when someone requests SSO. */
final class SsoClientRegistration implements ClientRegistrationRepository {
    private static final int TIMEOUT_MILLIS = 4_000;
    private static final int MAX_METADATA_BYTES = 128 * 1024;
    private static final Duration RETRY_AFTER = Duration.ofSeconds(15);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SsoSettings.Provider provider;
    private Instant retryOn = Instant.EPOCH;
    private ClientRegistration registration;

    SsoClientRegistration(SsoSettings.Provider provider) { this.provider = provider; }

    @Override
    public synchronized ClientRegistration findByRegistrationId(String registrationId) {
        if (!SsoSettings.REGISTRATION.equals(registrationId)) return null;
        if (registration != null) return registration;
        if (Instant.now().isBefore(retryOn)) throw new IllegalStateException("OIDC provider unavailable");
        try {
            var metadata = fetchMetadata(provider.issuer());
            if (!provider.issuer().toString().equals(metadata.get("issuer"))) {
                throw new IllegalArgumentException("OIDC issuer mismatch");
            }
            for (String key : new String[] { "authorization_endpoint", "token_endpoint", "jwks_uri" }) {
                if (!(metadata.get(key) instanceof String endpoint)) throw new IllegalArgumentException("Missing OIDC endpoint");
                SsoSettings.httpsUri(endpoint);
            }
            registration = ClientRegistrations.fromOidcConfiguration(metadata)
                .registrationId(SsoSettings.REGISTRATION).clientName(provider.name())
                .clientId(provider.clientId()).clientSecret(provider.clientSecret())
                .clientAuthenticationMethod(new ClientAuthenticationMethod(provider.method()))
                .redirectUri(provider.redirect().toString()).scope(provider.entraTenantId() == null
                    ? new String[] { OidcScopes.OPENID } : new String[] { OidcScopes.OPENID, OidcScopes.PROFILE })
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                .build();
            return registration;
        } catch (IOException | RuntimeException unavailable) {
            retryOn = Instant.now().plus(RETRY_AFTER);
            LoggerFactory.getLogger(SsoClientRegistration.class).warn("Single sign-on could not load valid provider metadata");
            throw new IllegalStateException("OIDC provider unavailable");
        }
    }

    private static Map<String, Object> fetchMetadata(URI issuer) throws IOException {
        var discovery = URI.create(issuer.toString().replaceFirst("/$", "") + "/.well-known/openid-configuration");
        var connection = (HttpsURLConnection) discovery.toURL().openConnection();
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != 200) throw new IOException("OIDC discovery failed");
            try (var contents = connection.getInputStream()) {
                byte[] body = contents.readNBytes(MAX_METADATA_BYTES + 1);
                if (body.length > MAX_METADATA_BYTES) throw new IOException("OIDC metadata too large");
                return JSON.readValue(body, new TypeReference<Map<String, Object>>() { });
            }
        } finally {
            connection.disconnect();
        }
    }
}

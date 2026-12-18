package com.tmsone.platform.iam;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class LoginThrottle {
    private static final RedisScript<Long> RESERVE_ATTEMPT = RedisScript.of("""
        local account = tonumber(redis.call('GET', KEYS[1]) or '0')
        local source = tonumber(redis.call('GET', KEYS[2]) or '0')
        local limit = tonumber(ARGV[1])
        local duration = tonumber(ARGV[2])
        local retry = math.max(0, math.ceil(redis.call('PTTL', KEYS[3]) / 1000))
        if retry == 0 and account >= limit then
            redis.call('SET', KEYS[3], '1', 'EX', duration)
            redis.call('EXPIRE', KEYS[1], duration)
            retry = duration
        end
        if source >= 100 then retry = math.max(retry, redis.call('TTL', KEYS[2])) end
        if retry > 0 or source >= 100 or redis.call('EXISTS', KEYS[3]) == 1 then return math.max(retry, 1) end

        local count = redis.call('INCR', KEYS[1])
        if count == 1 then redis.call('EXPIRE', KEYS[1], 300) end
        if count >= limit then
            redis.call('SET', KEYS[3], '1', 'EX', duration)
            redis.call('EXPIRE', KEYS[1], duration)
        end
        if redis.call('INCR', KEYS[2]) == 1 then redis.call('EXPIRE', KEYS[2], 60) end
        return 0
        """, Long.class);

    private final StringRedisTemplate redis;
    private final String keys;

    LoginThrottle(StringRedisTemplate redis, @Value("${spring.session.redis.namespace}") String sessionNamespace) {
        this.redis = redis;
        // Both keys share a Redis Cluster hash slot so reservation is atomic across API replicas.
        this.keys = sessionNamespace + ":auth:{tmsone-login}:";
    }

    long reserve(String username, String source, LoginSecurityPolicy.Effective policy) {
        return reserveKeys(accountKey("account", username, policy), keys + "source:" + digest(source), policy);
    }

    long reservePasswordChange(String username, String source, LoginSecurityPolicy.Effective policy) {
        return reserveKeys(accountKey("password-change", username, policy), keys + "password-change-source:" + digest(source), policy);
    }

    private long reserveKeys(String account, String source, LoginSecurityPolicy.Effective policy) {
        try {
            Long retryAfter = redis.execute(RESERVE_ATTEMPT, List.of(account, source, account + ":locked"),
                Integer.toString(policy.attempts()), Integer.toString(policy.lockoutMinutes() * 60));
            if (retryAfter != null) return retryAfter;
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        }
        throw unavailable(null);
    }

    void authenticated(String username, LoginSecurityPolicy.Effective policy) {
        clear(accountKey("account", username, policy));
    }

    void currentPasswordVerified(String username, LoginSecurityPolicy.Effective policy) {
        clear(accountKey("password-change", username, policy));
    }

    private void clear(String account) {
        try {
            redis.delete(List.of(account, account + ":locked"));
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        }
    }

    private String accountKey(String action, String username, LoginSecurityPolicy.Effective policy) {
        String identity = policy.accountId() == null ? username.toLowerCase(Locale.ROOT)
            : policy.accountId().toString() + ":" + policy.revision();
        return keys + action + ":" + digest(identity);
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ResponseStatusException unavailable(Exception cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Sign-in is temporarily unavailable", cause);
    }
}

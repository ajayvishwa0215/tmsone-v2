package com.tmsone.platform.control;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class SmtpPasswordCipher {
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final byte[] PURPOSE = "tmsone.platform.smtp.password.v1".getBytes(StandardCharsets.UTF_8);
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    SmtpPasswordCipher(@Value("${tmsone.smtp.settings-key:${TMSONE_SMTP_SETTINGS_KEY:}}") String value) {
        key = decodeKey(value);
    }

    boolean available() {
        return key != null;
    }

    byte[] seal(String password) {
        var nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(password.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw new IllegalStateException("SMTP password encryption is unavailable");
        }
    }

    String open(byte[] sealed) {
        if (!available() || sealed.length <= NONCE_BYTES + TAG_BITS / 8) {
            throw new IllegalStateException("SMTP password decryption is unavailable");
        }
        var buffer = ByteBuffer.wrap(sealed);
        var nonce = new byte[NONCE_BYTES];
        buffer.get(nonce);
        try {
            byte[] plain = cipher(Cipher.DECRYPT_MODE, nonce)
                .doFinal(sealed, NONCE_BYTES, buffer.remaining());
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("SMTP password decryption is unavailable");
        }
    }

    private Cipher cipher(int mode, byte[] nonce) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(PURPOSE);
        return cipher;
    }

    private static SecretKeySpec decodeKey(String value) {
        try {
            byte[] decoded = Base64.getDecoder().decode(value.strip());
            return decoded.length == 32 ? new SecretKeySpec(decoded, "AES") : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}

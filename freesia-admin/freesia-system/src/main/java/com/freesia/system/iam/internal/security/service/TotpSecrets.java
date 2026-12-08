package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

/** Same versioned AES-GCM approach as 46, with an IAM-only key namespace and authenticated purpose. */
@Component
public class TotpSecrets {
    private static final String PREFIX = "freesia.iam.security.keys.";
    private final Environment environment;
    private final SecureRandom random = new SecureRandom();
    public TotpSecrets(Environment environment) { this.environment = environment; }
    String currentVersion() { return environment.getProperty(PREFIX + "current"); }
    void validateVersion(String version) {
        try { cipher(Cipher.ENCRYPT_MODE, new UUID(0, 0), version, new byte[12]); }
        catch (GeneralSecurityException | IllegalArgumentException invalid) { throw unavailable(); }
    }
    record Sealed(String version, String cipher) { @Override public String toString() { return "Sealed[redacted]"; } }
    Sealed encrypt(UUID account, String secret) {
        String version = currentVersion();
        byte[] nonce = new byte[12]; random.nextBytes(nonce);
        byte[] plain = secret.getBytes(StandardCharsets.US_ASCII);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, account, version, nonce).doFinal(plain);
            return new Sealed(version, Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array()));
        } catch (GeneralSecurityException | IllegalArgumentException failure) { throw unavailable(); }
        finally { Arrays.fill(plain, (byte) 0); }
    }
    String decrypt(UUID account, String version, String sealed) {
        try {
            byte[] bytes = Base64.getDecoder().decode(sealed);
            if (bytes.length < 29) throw unavailable();
            byte[] plain = cipher(Cipher.DECRYPT_MODE, account, version, Arrays.copyOf(bytes, 12))
                    .doFinal(bytes, 12, bytes.length - 12);
            try { return new String(plain, StandardCharsets.US_ASCII); }
            finally { Arrays.fill(plain, (byte) 0); }
        } catch (GeneralSecurityException | IllegalArgumentException failure) { throw unavailable(); }
    }
    private Cipher cipher(int mode, UUID account, String version, byte[] nonce) throws GeneralSecurityException {
        if (version == null || !version.matches("[a-z0-9]{1,80}")) throw unavailable();
        String encoded = environment.getProperty(PREFIX + "versions." + version);
        if (encoded == null || encoded.length() > 64) throw unavailable();
        byte[] key = Base64.getDecoder().decode(encoded);
        try {
            if (key.length != 32) throw unavailable();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(("freesia.totp:" + account + ":" + version).getBytes(StandardCharsets.US_ASCII));
            return cipher;
        } finally { Arrays.fill(key, (byte) 0); }
    }
    private static ApiException unavailable() { return new ApiException(SecurityError.SECRET_UNAVAILABLE); }
}

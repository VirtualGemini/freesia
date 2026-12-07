package com.freesia.system.notification.internal.credential.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.internal.account.dto.SenderAccount;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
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

/** Deployment keys never enter the business database. A ciphertext belongs to one account and key version. */
@Component
public final class MailCredentials {
    private static final String PREFIX = "freesia.mail.credentials.";
    private final Environment environment;
    private final SecureRandom random = new SecureRandom();

    public MailCredentials(Environment environment) { this.environment = environment; }

    public record Sealed(String version, String cipher) {
        @Override public String toString() { return "Sealed[redacted]"; }
    }

    public Sealed encrypt(UUID id, String password) {
        String version = environment.getProperty(PREFIX + "current");
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] plain = password.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, id, version, nonce).doFinal(plain);
            return new Sealed(version, Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array()));
        } catch (GeneralSecurityException | IllegalArgumentException invalid) { throw unavailable(); }
        finally { Arrays.fill(plain, (byte) 0); }
    }

    public String decrypt(SenderAccount account) {
        try {
            byte[] sealed = Base64.getDecoder().decode(account.secretCipher());
            if (sealed.length < 29) throw unavailable();
            Cipher cipher = cipher(Cipher.DECRYPT_MODE, account.id(), account.secretKeyVersion(), Arrays.copyOf(sealed, 12));
            byte[] plain = cipher.doFinal(sealed, 12, sealed.length - 12);
            try { return new String(plain, StandardCharsets.UTF_8); } finally { Arrays.fill(plain, (byte) 0); }
        } catch (GeneralSecurityException | IllegalArgumentException invalid) { throw unavailable(); }
    }

    private Cipher cipher(int mode, UUID id, String version, byte[] nonce) throws GeneralSecurityException {
        if (version == null || !version.matches("[a-z0-9]{1,80}")) throw unavailable();
        String encoded = environment.getProperty(PREFIX + "keys." + version);
        if (encoded == null || encoded.length() > 64) throw unavailable();
        byte[] key = Base64.getDecoder().decode(encoded);
        try {
            if (key.length != 32) throw unavailable();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(("freesia.smtp:" + id + ":" + version).getBytes(StandardCharsets.US_ASCII));
            return cipher;
        } finally { Arrays.fill(key, (byte) 0); }
    }
    private static ApiException unavailable() { return new ApiException(MailErrorCode.SECRET_UNAVAILABLE); }
}

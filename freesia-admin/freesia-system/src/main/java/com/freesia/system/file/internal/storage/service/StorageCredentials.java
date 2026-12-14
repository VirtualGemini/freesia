package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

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

/** File-specific keyring. Bind the encrypted identity to the configuration, protocol and destination. */
@Component
final class StorageCredentials {
    private static final String PREFIX = "freesia.file.credentials.";
    private final Environment environment;
    private final JsonMapper json;
    private final SecureRandom random = new SecureRandom();

    StorageCredentials(Environment environment, JsonMapper json) { this.environment = environment; this.json = json; }

    record Login(String identity, String secret, String sessionToken) {
        @Override public String toString() { return "Login[redacted]"; }
    }

    Location.Access seal(UUID config, int type, String authority, String hostKey, Login login) {
        String version = environment.getProperty(PREFIX + "current");
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] plain = json.writeValueAsBytes(login);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, config, type, authority, hostKey, version, nonce).doFinal(plain);
            return new Location.Access(version, Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array()), hostKey);
        } catch (GeneralSecurityException | IllegalArgumentException invalid) { throw FileError.SECRET.error(); }
        finally { Arrays.fill(plain, (byte) 0); }
    }

    Login open(Location location) {
        var access = location.access();
        if (access == null) throw FileError.SECRET.error();
        try {
            byte[] sealed = Base64.getDecoder().decode(access.cipher());
            if (sealed.length < 29) throw FileError.SECRET.error();
            var cipher = cipher(Cipher.DECRYPT_MODE, location.configId(), location.storage(), location.target().authority(),
                    access.hostKey(), access.version(), Arrays.copyOf(sealed, 12));
            byte[] plain = cipher.doFinal(sealed, 12, sealed.length - 12);
            try { return json.readValue(plain, Login.class); } finally { Arrays.fill(plain, (byte) 0); }
        } catch (GeneralSecurityException | IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
            throw FileError.SECRET.error();
        }
    }

    private Cipher cipher(int mode, UUID id, int type, String authority, String hostKey, String version, byte[] nonce)
            throws GeneralSecurityException {
        if (version == null || !version.matches("[a-z0-9]{1,80}")) throw FileError.SECRET.error();
        String encoded = environment.getProperty(PREFIX + "keys." + version);
        if (encoded == null || encoded.length() > 64) throw FileError.SECRET.error();
        byte[] key = Base64.getDecoder().decode(encoded);
        try {
            if (key.length != 32) throw FileError.SECRET.error();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(("freesia.file:" + id + ":" + type + ":" + authority + ":" + hostKey + ":" + version)
                    .getBytes(StandardCharsets.UTF_8));
            return cipher;
        } finally { Arrays.fill(key, (byte) 0); }
    }
}

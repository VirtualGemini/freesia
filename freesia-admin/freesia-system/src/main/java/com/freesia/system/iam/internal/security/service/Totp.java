package com.freesia.system.iam.internal.security.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;

/** Velox's HMAC/counter/truncation and provisioning core, fixed to the selected TOTP contract. */
@Component
public class Totp {
    private final Clock clock;
    private final SecureRandom random;
    public Totp(@Qualifier("securityClock") ObjectProvider<Clock> clocks,
                @Qualifier("securityRandom") ObjectProvider<SecureRandom> randoms) {
        clock = clocks.getIfAvailable(Clock::systemUTC);
        random = randoms.getIfAvailable(SecureRandom::new);
    }
    String secret() {
        byte[] bytes = new byte[20]; random.nextBytes(bytes);
        try { return Base32.encode(bytes); } finally { Arrays.fill(bytes, (byte) 0); }
    }
    static String uri(String secret, String username, String product) {
        String issuer = URLEncoder.encode(product, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/" + issuer + ":" + URLEncoder.encode(username, StandardCharsets.UTF_8).replace("+", "%20")
                + "?secret=" + secret + "&issuer=" + issuer + "&algorithm=SHA1&digits=6&period=30";
    }
    /** Capture the clock once and return the absolute matched step for transactional consumption. */
    long verify(String secret, String supplied) {
        if (supplied == null || !supplied.matches("[0-9]{6}")) throw invalid();
        long current = clock.instant().getEpochSecond() / 30;
        byte[] key = Base32.decode(secret);
        try {
            for (long step = current - 1; step <= current + 1; step++) {
                if (step >= 0 && MessageDigest.isEqual(code(key, step).getBytes(StandardCharsets.US_ASCII),
                        supplied.getBytes(StandardCharsets.US_ASCII))) return step;
            }
            throw invalid();
        } finally { Arrays.fill(key, (byte) 0); }
    }
    private String code(byte[] key, long counter) {
        byte[] data = new byte[8];
        for (int i = 7; i >= 0; i--) { data[i] = (byte) (counter & 255); counter >>= 8; }
        try {
            Mac mac = Mac.getInstance("HmacSHA1"); mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 15;
            long binary = ((long) (hash[offset] & 127) << 24) | ((long) (hash[offset + 1] & 255) << 16)
                    | ((long) (hash[offset + 2] & 255) << 8) | (hash[offset + 3] & 255);
            String value = Long.toString(binary % 1_000_000);
            return "0".repeat(6 - value.length()) + value;
        } catch (GeneralSecurityException failure) { throw new ApiException(SecurityError.SECRET_UNAVAILABLE); }
    }
    private static ApiException invalid() { return new ApiException(SecurityError.VERIFICATION_FAILED); }
}

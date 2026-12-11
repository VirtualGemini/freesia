package com.freesia.system.iam.api;

import com.freesia.system.iam.internal.security.service.RotateTotpKeys;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

import java.util.Arrays;

/** Explicit operator command; key material comes from deployment secrets, never command arguments. */
public final class RotateTotpKeysCommand {
    private RotateTotpKeysCommand() {}

    public static void run(Class<?> application, String[] arguments) {
        String from = option(arguments, "--from-version=");
        String to = option(arguments, "--to-version=");
        if (from == null || to == null || !from.matches("[a-z0-9]{1,80}") || !to.matches("[a-z0-9]{1,80}") || from.equals(to))
            throw new IllegalArgumentException("Provide distinct --from-version and --to-version identifiers");
        if (Arrays.stream(arguments).anyMatch(value -> value.startsWith("--freesia.iam.security.keys.versions.")
                || value.startsWith("--key=") || value.startsWith("--key-material=")))
            throw new IllegalArgumentException("Provide TOTP encryption keys through deployment secrets, never command arguments");
        String[] configuration = Arrays.stream(arguments).skip(1)
                .filter(value -> !value.startsWith("--from-version=") && !value.startsWith("--to-version="))
                .toArray(String[]::new);
        var app = new SpringApplication(application);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (var context = app.run(configuration)) {
            var result = context.getBean(RotateTotpKeys.class).rotate(from, to);
            System.out.printf("TOTP key rotation completed: rotated=%d remaining=%d.%n", result.rotated(), result.remaining());
            if (result.remaining() != 0) throw new IllegalStateException("Old-key bindings remain; retain the old key and repeat the command");
        }
    }

    private static String option(String[] arguments, String prefix) {
        var values = Arrays.stream(arguments).filter(value -> value.startsWith(prefix)).toList();
        if (values.size() != 1) return null;
        return values.getFirst().substring(prefix.length());
    }
}

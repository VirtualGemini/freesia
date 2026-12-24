package com.freesia.system;

import com.freesia.system.file.api.FileOperationRecovery;
import com.freesia.system.iam.api.AdministratorBootstrap;
import com.freesia.system.iam.api.TotpKeyRotation;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.modulith.Modulithic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

/** Runs system integration tests without a dependency on the executable server module. */
@SpringBootApplication
@Import(FreesiaSystemConfiguration.class)
@Modulithic(systemName = "Freesia Admin")
public class SystemTestApplication {
    public static void main(String[] args) throws IOException {
        if (args.length == 0 || args[0].startsWith("--")) {
            SpringApplication.run(SystemTestApplication.class, args);
            return;
        }

        // Exercise the use cases in separate JVMs. The server tests own the actual CLI contract.
        var options = new SimpleCommandLinePropertySource(args);
        var app = new SpringApplication(SystemTestApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        String[] configuration = Arrays.stream(args)
                .filter(arg -> arg.startsWith("--spring.") || arg.startsWith("--freesia.")).toArray(String[]::new);
        try (var context = app.run(configuration)) {
            switch (args[0]) {
                case "bootstrap-admin" -> {
                    var file = Path.of(options.getProperty("password-file"));
                    char[] password = Files.readString(file).replaceFirst("\\r?\\n$", "").toCharArray();
                    try {
                        String username = options.containsProperty("username") ? options.getProperty("username") : "Freesia";
                        context.getBean(AdministratorBootstrap.class).initialize(username, password);
                        System.out.println("Administrator initialization completed.");
                    } finally {
                        Arrays.fill(password, '\0');
                    }
                }
                case "rotate-totp-keys" -> {
                    var result = context.getBean(TotpKeyRotation.class).rotate(
                            options.getProperty("from-version"), options.getProperty("to-version"));
                    System.out.println("TOTP key rotation completed: " + result);
                    if (result.remaining() != 0) throw new IllegalStateException("Old-key bindings remain");
                }
                case "reconcile-file-operations" -> {
                    if (!options.containsProperty("confirm-writers-stopped")) {
                        throw new IllegalArgumentException("Missing --confirm-writers-stopped");
                    }
                    var config = UUID.fromString(options.getProperty("config-id"));
                    var result = context.getBean(FileOperationRecovery.class).run(config);
                    System.out.println(result);
                    if (result.failed() != 0) throw new IllegalStateException("Recovery failed");
                }
                default -> throw new IllegalArgumentException("Unknown test operation");
            }
        }
    }
}

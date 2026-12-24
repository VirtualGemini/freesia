package com.freesia.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class OperatorCommandsTest extends IntegrationTest {
    @TempDir Path directory;

    @Test
    void rejectsInlineSecretsAndUnconfirmedRecoveryBeforeStartingSpring() {
        assertThatIllegalArgumentException().isThrownBy(() -> FreesiaAdminApplication.main(
                new String[]{"bootstrap-admin", "--password=inline"})).withMessageContaining("--password-file");
        assertThatIllegalArgumentException().isThrownBy(() -> FreesiaAdminApplication.main(
                new String[]{"rotate-totp-keys", "--from-version=old", "--to-version=next", "--key=inline"}))
                .withMessageContaining("deployment secrets");
        assertThatIllegalArgumentException().isThrownBy(() -> FreesiaAdminApplication.main(
                new String[]{"reconcile-file-operations", "--config-id=" + UUID.randomUUID()}))
                .withMessageContaining("--confirm-writers-stopped");
    }

    @Test
    void operatorCommandsRunToCompletionWithoutStartingHttp() throws Exception {
        // Reuse the test container but never bootstrap the database used by the server tests.
        database(POSTGRES.getJdbcUrl()).sql("CREATE DATABASE operator_commands").update();
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/operator_commands");
        var jdbc = database(url);
        String password = UUID.randomUUID().toString();
        Path secret = Files.writeString(directory.resolve("password"), password + "\r\n");
        assertThat(run(url, "bootstrap-admin", "--password-file=" + secret))
                .contains("Administrator initialization completed.").doesNotContain(password);
        assertThat(jdbc.sql("SELECT username FROM freesia.sys_account").query(String.class).single()).isEqualTo("Freesia");
        assertThat(run(url, "rotate-totp-keys", "--from-version=old", "--to-version=next"))
                .contains("TOTP key rotation completed: rotated=0 remaining=0.");
        UUID config = jdbc.sql("SELECT id FROM freesia.sys_file_config WHERE storage=11 AND NOT enabled")
                .query(UUID.class).single();
        assertThat(run(url, "reconcile-file-operations", "--config-id=" + config, "--confirm-writers-stopped"))
                .contains("File recovery: cleaned=0 retryable=0 failed=0");
    }

    private JdbcClient database(String url) {
        return JdbcClient.create(new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private String run(String url, String... args) throws Exception {
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                FreesiaAdminApplication.class.getName());
        builder.command().addAll(List.of(args));
        var env = builder.environment();
        env.put("SPRING_PROFILES_ACTIVE", "test");
        env.put("FREESIA_DB_URL", url);
        env.put("FREESIA_DB_USERNAME", POSTGRES.getUsername());
        env.put("FREESIA_DB_PASSWORD", POSTGRES.getPassword());
        env.put("SPRING_DATASOURCE_HIKARI_INITIALIZATIONFAILTIMEOUT", "10000");
        env.put("FREESIA_REDIS_HOST", VALKEY.getHost());
        env.put("FREESIA_REDIS_PORT", VALKEY.getFirstMappedPort().toString());
        env.put("FREESIA_REDIS_PASSWORD", "");
        env.put("FREESIA_FILE_ROOT", directory.resolve("files").toString());
        if (args[0].equals("rotate-totp-keys")) {
            var random = new SecureRandom();
            env.put("FREESIA_IAM_SECURITY_KEYS_CURRENT", "next");
            env.put("FREESIA_IAM_SECURITY_KEYS_VERSIONS_OLD", Base64.getEncoder().encodeToString(random.generateSeed(32)));
            env.put("FREESIA_IAM_SECURITY_KEYS_VERSIONS_NEXT", Base64.getEncoder().encodeToString(random.generateSeed(32)));
        }
        Path output = directory.resolve(args[0] + ".log");
        Process process = builder.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertThat(process.waitFor(45, TimeUnit.SECONDS)).as("%s did not exit", args[0]).isTrue();
            String log = Files.readString(output);
            assertThat(process.exitValue()).as("%s", log).isZero();
            assertThat(log).doesNotContain("Tomcat started");
            return log;
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}

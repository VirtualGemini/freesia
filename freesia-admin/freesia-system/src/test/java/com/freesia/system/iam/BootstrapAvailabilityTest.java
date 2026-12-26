package com.freesia.system.iam;

import com.freesia.system.SystemTestApplication;
import com.freesia.system.TestInfrastructure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BootstrapAvailabilityTest {
    private static final TestInfrastructure ENV = TestInfrastructure.isolated();

    @TempDir Path temporary;

    @Test
    void aBlankBootstrapSecretIsRejectedBeforeCompletingTheInitializationMarker() throws Exception {
        Path secret=temporary.resolve("blank.secret");
        Files.writeString(secret,"            ");
        Path output=temporary.resolve("blank-bootstrap.log");
        var command=List.of(
                Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(),"bootstrap-admin","--username=blank-owner","--password-file="+secret,
                "--spring.datasource.url="+ENV.url(),"--spring.datasource.username="+ENV.username(),
                "--spring.datasource.password="+ENV.password(),"--spring.data.redis.host="+ENV.redisHost(),
                "--spring.data.redis.port=" + ENV.redisPort(),
                "--spring.data.redis.database=" + ENV.redisDatabase(),"--spring.main.banner-mode=off");
        Process process=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        boolean ended=process.waitFor(30,TimeUnit.SECONDS);
        if(!ended)process.destroyForcibly();
        assertThat(ended).isTrue();
        assertThat(process.exitValue()).isNotZero();
        assertThat(Files.readString(output)).contains("Password must not be empty or whitespace.")
                .doesNotContain("Administrator initialization completed.");
    }

    @ParameterizedTest
    @CsvSource({"zh,1,系统组织", "en,300,System Organization"})
    void anyNonblankSecretCanInitializeAnAdministratorWithoutStrengthChecks(
            String language, int length, String rootName) throws Exception {
        var database = TestInfrastructure.isolated();
        Path secret = temporary.resolve("nonblank.secret");
        String password = "1".repeat(length);
        Files.writeString(secret, password);
        Path output = temporary.resolve("nonblank-bootstrap.log");
        var command = List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(), "bootstrap-admin",
                "--password-file=" + secret,
                "--spring.datasource.url=" + database.url(),
                "--spring.datasource.username=" + database.username(),
                "--spring.datasource.password=" + database.password(),
                "--spring.data.redis.host=" + database.redisHost(),
                "--spring.data.redis.port=" + database.redisPort(),
                "--spring.data.redis.database=" + database.redisDatabase(),
                "--spring.main.banner-mode=off");
        var builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("FREESIA_DB_LANGUAGE", language);
        Process process = builder.start();
        boolean ended = process.waitFor(30, TimeUnit.SECONDS);
        if (!ended) process.destroyForcibly();
        assertThat(ended).isTrue();
        assertThat(process.exitValue()).withFailMessage(() -> {
            try { return Files.readString(output); }
            catch (java.io.IOException failure) { return failure.toString(); }
        }).isZero();
        assertThat(Files.readString(output)).contains("Administrator initialization completed.");
        var jdbc = JdbcClient.create(new DriverManagerDataSource(
                database.url(), database.username(), database.password()));
        assertThat(jdbc.sql("""
                SELECT a.password_hash FROM freesia.sys_account a
                JOIN freesia.sys_organization o ON o.id=a.organization_id AND o.is_root
                JOIN freesia.sys_account_role ar ON ar.account_id=a.id
                JOIN freesia.sys_role r ON r.id=ar.role_id AND r.built_in AND r.role_code='R_SUPER'
                JOIN freesia.sys_profile p ON p.account_id=a.id
                WHERE a.username='Freesia' AND o.name=:root AND p.language=:language
                """).param("root", rootName).param("language", language)
                .query(String.class).single()).startsWith("$argon2id$");
        assertThat(jdbc.sql("SELECT completed_at IS NOT NULL FROM freesia.sys_bootstrap WHERE purpose='first-super'")
                .query(Boolean.class).single()).isTrue();
    }

    @Test
    void aStartupWithoutValkeyFailsInsteadOfStartingWithLocalSessionState() throws Exception {
        Path output = temporary.resolve("startup.log");
        // No password and no bootstrap operation: a normal application start must fail.
        var command = List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SystemTestApplication.class.getName(),
                "--server.port=0",
                "--spring.datasource.url=" + ENV.url(),
                "--spring.datasource.username=" + ENV.username(),
                "--spring.datasource.password=" + ENV.password(),
                "--spring.data.redis.host=127.0.0.1",
                "--spring.data.redis.port=1",
                "--spring.data.redis.connect-timeout=300ms",
                "--spring.data.redis.timeout=300ms",
                "--spring.main.banner-mode=off");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        boolean ended = process.waitFor(30, TimeUnit.SECONDS);
        if (!ended) process.destroyForcibly();
        assertThat(ended).isTrue();
        assertThat(process.exitValue()).isNotZero();
        assertThat(Files.readString(output)).contains("Valkey is required at startup").doesNotContain("START SUCCESS");
    }
}

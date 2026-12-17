package com.freesia.system.iam;

import com.freesia.system.SystemTestApplication;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;

/** Second JVM sharing the HTTP fixture's PostgreSQL, Valkey and RFC 6238 test time. */
record SecurityTestPeer(Process process, int port) implements AutoCloseable {
    @TestConfiguration
    static class VectorTime {
        @Bean Clock securityClock() { return Clock.fixed(Instant.ofEpochSecond(59), ZoneOffset.UTC); }
    }

    public static void main(String[] args) {
        var context = new SpringApplication(SystemTestApplication.class, VectorTime.class).run(args);
        System.out.println("SECURITY_PEER_PORT=" + context.getEnvironment().getRequiredProperty("local.server.port"));
    }

    static SecurityTestPeer start(PostgreSQLContainer postgres, GenericContainer<?> valkey, Path directory) throws Exception {
        Path log = directory.resolve("peer.log");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                SecurityTestPeer.class.getName(), "--server.port=0", "--spring.profiles.active=test",
                "--spring.datasource.url=" + postgres.getJdbcUrl(), "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(), "--spring.data.redis.host=" + valkey.getHost(),
                "--spring.data.redis.port=" + valkey.getMappedPort(6379), "--spring.data.redis.password=",
                "--freesia.iam.security.keys.current=test",
                "--freesia.iam.security.keys.versions.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            var ready = java.util.regex.Pattern.compile("SECURITY_PEER_PORT=(\\d+)\\R");
            long deadline = System.nanoTime() + Duration.ofSeconds(40).toNanos();
            while (process.isAlive() && System.nanoTime() < deadline) {
                var match = ready.matcher(Files.readString(log));
                if (match.find()) return new SecurityTestPeer(process, Integer.parseInt(match.group(1)));
                Thread.sleep(100);
            }
            throw new IllegalStateException("Security peer did not start: " + Files.readString(log));
        } catch (Exception failure) {
            process.destroyForcibly();
            throw failure;
        }
    }

    @Override public void close() throws InterruptedException {
        process.destroy();
        if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
    }
}

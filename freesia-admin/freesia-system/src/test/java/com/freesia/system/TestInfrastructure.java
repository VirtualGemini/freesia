package com.freesia.system;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

/** One disposable server pair per test JVM. Each fixture and its child processes get their own databases. */
public final class TestInfrastructure {
    private static final int DATABASES = 64;
    private static final AtomicInteger NEXT = new AtomicInteger();
    private static final AtomicInteger NEXT_REDIS = new AtomicInteger();
    private static class SharedPostgres {
        static final PostgreSQLContainer INSTANCE = new PostgreSQLContainer("postgres:18.4");
        static { INSTANCE.start(); }
    }

    private static class SharedValkey {
        static final GenericContainer<?> INSTANCE = valkeyContainer()
                .withCommand("valkey-server", "--databases", Integer.toString(DATABASES));
        static { INSTANCE.start(); }
    }

    public static GenericContainer<?> valkeyContainer() {
        return new GenericContainer<>("valkey/valkey:8.1.6-alpine").withExposedPorts(6379);
    }

    public static TestInfrastructure isolated() {
        int index = NEXT_REDIS.incrementAndGet();
        if (index >= DATABASES) throw new IllegalStateException("Test database capacity exceeded");
        return new TestInfrastructure(SharedPostgres.INSTANCE, SharedValkey.INSTANCE, index);
    }

    /** Fault tests pause their class-scoped @Container, never the shared Valkey. */
    public static TestInfrastructure withDedicatedValkey(GenericContainer<?> valkey) {
        return new TestInfrastructure(SharedPostgres.INSTANCE, valkey, 0);
    }

    public static TestInfrastructure dedicated(PostgreSQLContainer postgres, GenericContainer<?> valkey) {
        postgres.start();
        return new TestInfrastructure(postgres, valkey, 0);
    }

    private final PostgreSQLContainer postgres;
    private final GenericContainer<?> valkey;
    private final int index;
    private final String database;

    private TestInfrastructure(PostgreSQLContainer postgres, GenericContainer<?> valkey, int index) {
        this.postgres = postgres;
        // PER_CLASS Spring test instances resolve dynamic properties before JUnit's @Container beforeAll.
        if (index == 0) valkey.start();
        this.index = index;
        this.valkey = valkey;
        this.database = "fixture_" + NEXT.incrementAndGet();
        try (var connection = postgres.createConnection(""); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot initialize " + database, failure);
        }
    }

    public String database() { return database; }
    public String host() { return postgres.getHost(); }
    public int port() { return postgres.getMappedPort(5432); }
    public String url() { return "jdbc:postgresql://" + host() + ":" + port() + "/" + database; }
    public String username() { return postgres.getUsername(); }
    public String password() { return postgres.getPassword(); }
    public Connection connect() throws SQLException { return DriverManager.getConnection(url(), username(), password()); }
    public String redisHost() { return valkey.getHost(); }
    public int redisPort() { return valkey.getFirstMappedPort(); }
    public int redisDatabase() { return index; }

    /** Dump only this disposable database and restore to a fresh sibling, never over the source. */
    TestInfrastructure restoredCopy() throws IOException, InterruptedException {
        var copy = isolated();
        if (copy.postgres != postgres) throw new IllegalStateException("Expected the shared PostgreSQL fixture");
        var result = postgres.execInContainer("sh", "-ec", """
                archive=$(mktemp)
                trap 'rm -f "$archive"' EXIT
                pg_dump -U "$1" --format=custom --file="$archive" "$2"
                pg_restore -U "$1" --single-transaction --exit-on-error --dbname="$3" "$archive"
                """, "restore-fixture", username(), database, copy.database);
        if (result.getExitCode() != 0) throw new IOException("Fixture backup or restore failed: " + result.getStderr());
        return copy;
    }

    public void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", this::url);
        registry.add("spring.datasource.username", this::username);
        registry.add("spring.datasource.password", this::password);
        registry.add("spring.data.redis.host", this::redisHost);
        registry.add("spring.data.redis.port", this::redisPort);
        registry.add("spring.data.redis.database", this::redisDatabase);
        registry.add("spring.data.redis.password", () -> "");
    }
}

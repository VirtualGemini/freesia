// Standalone pgJDBC observer for failure_reuse.py. Only connects over isolated loopback.
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.StringJoiner;
import org.postgresql.PGConnection;

public final class FailureProbe {
    private static final String URL = "jdbc:postgresql://127.0.0.1:5432/freesia_benchmark"
            + "?sslmode=disable&connectTimeout=5&socketTimeout=20";

    private static String counters(Connection db) throws SQLException {
        try (var query = db.createStatement();
                var rows = query.executeQuery("""
                        SELECT name, custom_plans, generic_plans FROM pg_prepared_statements
                        WHERE NOT from_sql AND (statement LIKE 'WITH page_rows AS MATERIALIZED%'
                            OR statement LIKE 'WITH covered AS MATERIALIZED%'
                            OR statement LIKE 'SELECT totals.total, rows.* FROM%')
                        """)) {
            if (!rows.next()) return "-\t0\t0";
            String counts = rows.getString(1) + "\t" + rows.getLong(2) + "\t" + rows.getLong(3);
            if (rows.next()) throw new SQLException("Ambiguous prepared statement");
            return counts;
        }
    }

    // Capture the actual execution, never an extra EXPLAIN that would change plan history.
    private static String plan(PreparedStatement query) throws SQLException {
        for (var warning = query.getWarnings(); warning != null; warning = warning.getNextWarning()) {
            String text = warning.getMessage();
            int start = text.indexOf("plan:\n{");
            if (start >= 0) {
                return Base64.getEncoder().encodeToString(text.substring(start + 6).getBytes(StandardCharsets.UTF_8));
            }
        }
        throw new SQLException("No auto_explain JSON notice");
    }

    // Hash the ordered labels and nullable values. Normalize binary/text timestamp output.
    private static String fingerprint(ResultSet rows) throws SQLException, NoSuchAlgorithmException {
        var hash = MessageDigest.getInstance("SHA-256");
        var fields = rows.getMetaData();
        for (int i = 1; i <= fields.getColumnCount(); i++) {
            hash.update(fields.getColumnLabel(i).getBytes(StandardCharsets.UTF_8));
            hash.update((byte) 0);
            String value = rows.getString(i);
            if (value != null) {
                if ("event_at".equals(fields.getColumnLabel(i)) || "created_at".equals(fields.getColumnLabel(i))) {
                    var time = rows.getObject(i, OffsetDateTime.class).toInstant();
                    value = Long.toString(time.getEpochSecond() * 1_000_000 + time.getNano() / 1000);
                }
                hash.update((byte) 1);
                hash.update(value.getBytes(StandardCharsets.UTF_8));
            }
            hash.update((byte) 0);
        }
        return HexFormat.of().formatHex(hash.digest());
    }

    private static void execute(Connection db, String sql, String line, boolean full)
            throws SQLException, NoSuchAlgorithmException {
        // Reopen the statement as a request-scoped JdbcClient would. The driver owns its cache.
        try (var query = db.prepareStatement(sql)) {
            String[] values = line.split(" ");
            for (int i = 0; i < values.length; i++) {
                if (values[i].contains("T")) query.setObject(i + 1, OffsetDateTime.parse(values[i]));
                else query.setInt(i + 1, Integer.parseInt(values[i]));
            }
            var page = new StringJoiner(",");
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    page.add(full ? fingerprint(rows) : rows.getString("total") + ":" + rows.getString("id") + ":"
                            + rows.getString("result") + ":" + rows.getString("business_code")
                            + ":" + rows.getString("http_status"));
                }
            }
            System.out.println(counters(db) + "\t" + page + "\t" + plan(query));
        }
    }

    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        try (var db = DriverManager.getConnection(URL, "plan_reader", input.readLine())) {
            try (var statement = db.createStatement();
                    var rows = statement.executeQuery("""
                            SELECT current_setting('transaction_read_only'), current_setting('plan_cache_mode'),
                                   pg_backend_pid()
                            """)) {
                if (!rows.next() || !"on".equals(rows.getString(1)) || !"auto".equals(rows.getString(2))) {
                    throw new SQLException("Expected read-only automatic planning");
                }
                System.out.println(rows.getInt(3) + "\t" + db.unwrap(PGConnection.class).getPrepareThreshold()
                        + "\t" + db.getMetaData().getDriverVersion() + "\t" + Runtime.version());
            }
            String sql = input.readLine();
            for (String line; (line = input.readLine()) != null; ) execute(db, sql, line, args.length != 0);
        }
    }
}

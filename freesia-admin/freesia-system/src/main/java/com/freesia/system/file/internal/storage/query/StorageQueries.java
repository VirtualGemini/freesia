package com.freesia.system.file.internal.storage.query;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.dto.Page;
import com.freesia.system.file.internal.management.query.PageQuery;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import com.freesia.system.audit.api.ArchiveStorage.Destination;
import java.util.Optional;
import java.util.UUID;

@Component
public class StorageQueries {
    public static final String ACCESS = """
             LEFT JOIN freesia.sys_file_access a ON a.config_id=r.config_id AND a.authority=r.authority
            """;
    public static final String POSITION = """
             r.config_id,r.id revision_id,r.base_path,r.endpoint,r.port,r.ftp_mode,r.bucket,r.region,r.path_style,
             a.key_version,a.secret_cipher,a.host_key
            """;
    private static final String FROM = """
             FROM freesia.sys_file_config c JOIN freesia.sys_file_config_revision r
             ON c.id=r.config_id AND c.revision=r.revision
            """ + ACCESS + " WHERE NOT c.deleted";
    private static final String FIELDS = "SELECT c.*," + POSITION;
    public record View(UUID id, String name, int storage, Map<String,Object> config, boolean master, int enabled,
                       String remark, Instant createTime, Instant updateTime) {}
    private final JdbcClient jdbc;
    public StorageQueries(JdbcClient jdbc) { this.jdbc = jdbc; }
    public UUID allocate() { return jdbc.sql("SELECT uuidv7()").query(UUID.class).single(); }
    /** Verify shape before sending headers. No content or open cursor leaves the database here. */
    public boolean hasCompleteContent(UUID id, long size, int chunkSize) {
        return jdbc.sql("""
                SELECT count(*)=:blocks AND max(chunk_no)=:blocks-1
                    AND bool_and(octet_length(content)=CASE WHEN chunk_no=:blocks-1 THEN :lastSize ELSE :chunkSize END)
                FROM freesia.sys_file_content WHERE object_id=:id
                """).param("id", id).param("blocks", Math.ceilDiv(size, chunkSize))
                .param("chunkSize", chunkSize).param("lastSize", (size - 1) % chunkSize + 1)
                .query(Boolean.class).single();
    }
    public boolean hasContent(UUID id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM freesia.sys_file_content WHERE object_id=:id)")
                .param("id", id).query(Boolean.class).single();
    }
    public Optional<byte[]> chunk(UUID id, int number) {
        return jdbc.sql("SELECT content FROM freesia.sys_file_content WHERE object_id=:id AND chunk_no=:number")
                .param("id", id).param("number", number).query(byte[].class).optional();
    }
    public void requireDisabled(UUID config) {
        boolean disabled = jdbc.sql("SELECT NOT enabled FROM freesia.sys_file_config WHERE id=:id AND NOT deleted FOR SHARE")
                .param("id", config).query(Boolean.class).optional().orElseThrow(FileError.SETTINGS_MISSING::error);
        if (!disabled) throw new IllegalStateException("Disable the target before running file recovery");
    }

    public record Interrupted(StoredObject object, String state, UUID fileId) {}
    public Interrupted nextInterrupted(UUID config, UUID after) {
        return jdbc.sql("""
                SELECT c.id,c.storage,o.id object_id,o.state,f.id file_id,%s
                FROM freesia.sys_file_config c JOIN freesia.sys_file_config_revision r ON r.config_id=c.id
                JOIN freesia.sys_file_object o ON o.revision_id=r.id
                LEFT JOIN freesia.sys_file f ON f.object_id=o.id
                %s
                WHERE c.id=:config AND NOT c.enabled AND NOT c.deleted AND o.id>:after
                  AND o.purpose IN ('FILE','AVATAR','PROBE','ARCHIVE') AND o.state<>'DELETED'
                  AND ((o.state IN ('WRITING','CLEANUP') AND f.id IS NULL)
                    OR (o.state='DELETING' AND o.purpose IN ('FILE','AVATAR') AND f.id IS NOT NULL AND f.deleted_at IS NULL))
                ORDER BY o.id LIMIT 1 FOR UPDATE OF o
                """.formatted(POSITION, ACCESS)).param("config", config).param("after", after).query((r, row) -> new Interrupted(
                new StoredObject(r.getObject("object_id", UUID.class), location(r, row)),
                r.getString("state"), r.getObject("file_id", UUID.class))).optional().orElse(null);
    }
    public Optional<StoredObject> expiredStage(long graceSeconds) {
        return jdbc.sql("""
                SELECT o.id,c.storage,%s FROM freesia.sys_file_direct d
                JOIN freesia.sys_file_object o ON o.id=d.object_id
                JOIN freesia.sys_file_config_revision r ON r.id=o.revision_id
                JOIN freesia.sys_file_config c ON c.id=r.config_id
                %s
                WHERE d.expires_at < now() - :grace * interval '1 second'
                  AND o.purpose='DIRECT' AND o.state='CLEANUP'
                  AND (o.updated_at < d.expires_at OR o.updated_at < now() - interval '5 minutes')
                ORDER BY d.expires_at,o.id LIMIT 1 FOR UPDATE OF o SKIP LOCKED
                """.formatted(POSITION, ACCESS)).param("grace", graceSeconds)
                .query((r, row) -> new StoredObject(r.getObject("id", UUID.class), location(r, row))).optional();
    }
    public List<Destination> archiveTargets(UUID id) {
        String sql = "SELECT id,name FROM freesia.sys_file_config WHERE enabled AND NOT deleted";
        var query = id == null ? jdbc.sql(sql + " ORDER BY name,id")
                : jdbc.sql(sql + " AND id=:id FOR SHARE").param("id", id);
        return query.query(Destination.class).list();
    }
    public StoredObject archive(UUID id, boolean writing) {
        return jdbc.sql("""
                SELECT c.storage,%s FROM freesia.sys_file_object o
                JOIN freesia.sys_file_config_revision r ON r.id=o.revision_id
                JOIN freesia.sys_file_config c ON c.id=r.config_id
                %s WHERE o.id=:id AND o.purpose='ARCHIVE' AND NOT c.deleted
                AND (o.state='WRITING' OR (NOT :writing AND o.state='READY'))
                """.formatted(POSITION, ACCESS)).param("id", id).param("writing", writing)
                .query((rs,n) -> new StoredObject(id, location(rs,n))).optional().orElseThrow(FileError.MISSING::error);
    }
    public Optional<Location> current() {
        return jdbc.sql(FIELDS + FROM + " AND c.is_default AND c.enabled").query(StorageQueries::location).optional();
    }
    public record Filter(Integer page, Integer size, String name, Integer storage, Integer enabled,
                         Instant createTimeStart, Instant createTimeEnd, Instant updateTimeStart, Instant updateTimeEnd) {}
    public Page<View> page(Filter filter) {
        if (filter.enabled() != null && filter.enabled() != 0 && filter.enabled() != 1) throw FileError.INVALID.error();
        var query = new PageQuery(FROM);
        query.filter("name", "c.name ILIKE '%' || :name || '%'", filter.name());
        query.filter("storage", "c.storage=:storage", filter.storage());
        query.filter("enabled", "c.enabled=:enabled", filter.enabled() == null ? null : filter.enabled() == 1);
        query.filter("cs", "c.created_at>=:cs", filter.createTimeStart());
        query.filter("ce", "c.created_at<=:ce", filter.createTimeEnd());
        query.filter("us", "c.updated_at>=:us", filter.updateTimeStart());
        query.filter("ue", "c.updated_at<=:ue", filter.updateTimeEnd());
        return query.fetch(jdbc, FIELDS, "c.created_at DESC,c.id DESC", filter.page(), filter.size(), StorageQueries::view);
    }
    public Location location(UUID id) {
        return jdbc.sql(FIELDS + FROM + " AND c.id=:id").param("id", id).query(StorageQueries::location)
                .optional().orElseThrow(FileError.SETTINGS_MISSING::error);
    }
    public View get(UUID id) {
        return jdbc.sql(FIELDS + FROM + " AND c.id=:id").param("id", id).query(StorageQueries::view)
                .optional().orElseThrow(FileError.SETTINGS_MISSING::error);
    }
    public static Location location(ResultSet r, int row) throws SQLException {
        var target = new Location.Target(r.getString("base_path"), r.getString("endpoint"), r.getObject("port", Integer.class),
                r.getString("ftp_mode"), r.getString("bucket"), r.getString("region"), r.getBoolean("path_style"));
        var access = r.getString("key_version") == null ? null : new Location.Access(r.getString("key_version"),
                r.getString("secret_cipher"), r.getString("host_key"));
        return new Location(r.getObject("config_id", UUID.class), r.getObject("revision_id", UUID.class),
                r.getInt("storage"), target, access);
    }
    private static View view(ResultSet r, int row) throws SQLException {
        var loc = location(r, row);
        return new View(loc.configId(), r.getString("name"), loc.storage(), loc.settings(),
                r.getBoolean("is_default"), r.getBoolean("enabled") ? 1 : 0, r.getString("remark"),
                r.getTimestamp("created_at").toInstant(), r.getTimestamp("updated_at").toInstant());
    }
}

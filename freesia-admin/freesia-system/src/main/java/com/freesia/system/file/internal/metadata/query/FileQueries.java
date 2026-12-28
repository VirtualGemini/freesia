package com.freesia.system.file.internal.metadata.query;

import com.freesia.system.file.api.FileAuthority.Scope;
import com.freesia.system.file.api.PublicImages.Slot;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.dto.Page;
import com.freesia.system.file.internal.management.query.PageQuery;
import com.freesia.system.file.internal.metadata.dto.FileView;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

@Component
public final class FileQueries {
    private static final List<String> PUBLIC_SLOTS = Arrays.stream(Slot.values()).map(Enum::name).toList();

    public byte[] publicImage(UUID id) {
        return jdbc.sql("SELECT content FROM freesia.sys_brand_image WHERE id=:id AND slot IN (:slots)")
                .param("id", id).param("slots", PUBLIC_SLOTS)
                .query((rs, n) -> rs.getBytes(1)).optional().orElseThrow(FileError.MISSING::error);
    }

    public record Filter(Integer page, Integer size, String name, String type, Long sizeMinBytes, Long sizeMaxBytes,
                         Instant uploadTimeStart, Instant uploadTimeEnd) {}
    public record Entry(FileView file, StoredObject object) {}
    private static final String FIELDS = """
            SELECT f.*,o.content_type,o.size_bytes,o.state,c.storage,
            """ + StorageQueries.POSITION;
    private static final String FILES = """
             FROM freesia.sys_file f JOIN freesia.sys_file_object o ON o.id=f.object_id
            """;
    private static final String STORAGE = """
             JOIN freesia.sys_file_config_revision r ON r.id=o.revision_id
             JOIN freesia.sys_file_config c ON c.id=r.config_id
            """;
    private static final String VISIBLE = """
             WHERE f.deleted_at IS NULL AND o.purpose IN ('FILE','AVATAR') AND o.state IN ('READY','DELETE_FAILED','DELETING')
            """;
    private static final String FROM = FILES + STORAGE + StorageQueries.ACCESS + VISIBLE;
    private static final String PAGE = """
            SELECT o.*,r.config_id,c.storage FROM (
                SELECT f.id,f.name,f.uploader_id,f.organization_id,f.uploaded_at,f.visibility,
                       o.content_type,o.size_bytes,o.state,o.revision_id
            """;
    private static final String PAGE_STORAGE = ") o " + STORAGE + " ORDER BY o.uploaded_at DESC,o.id DESC";
    private final JdbcClient jdbc;
    public FileQueries(JdbcClient jdbc) { this.jdbc = jdbc; }

    private PageQuery scoped(Scope scope, String from) {
        var query = new PageQuery(from);
        var params = new HashMap<String, Object>();
        query.where(scope.range().predicate("f.uploader_id", "f.organization_id", params), params);
        return query;
    }
    public Page<FileView> page(Scope scope, Filter input) {
        if (input.sizeMinBytes() != null && input.sizeMinBytes() < 0 || input.sizeMaxBytes() != null &&
                (input.sizeMaxBytes() < 0 || input.sizeMinBytes() != null && input.sizeMinBytes() > input.sizeMaxBytes())) {
            throw FileError.INVALID_INPUT.error();
        }
        var query = scoped(scope, FILES + VISIBLE);
        query.filter("name", "f.name ILIKE '%' || :name || '%'", input.name());
        query.filter("type", "o.content_type=:type", input.type());
        query.filter("min", "o.size_bytes>=:min", input.sizeMinBytes());
        query.filter("max", "o.size_bytes<=:max", input.sizeMaxBytes());
        query.filter("start", "f.uploaded_at>=:start", input.uploadTimeStart());
        query.filter("end", "f.uploaded_at<=:end", input.uploadTimeEnd());
        // Both storage links are mandatory foreign keys. Only the page needs their public metadata.
        return query.fetch(jdbc, PAGE, "f.uploaded_at DESC,f.id DESC", input.page(), input.size(),
                PAGE_STORAGE, FileQueries::view);
    }
    public List<String> types(Scope scope) {
        return scoped(scope, FILES + VISIBLE).select(jdbc, "SELECT DISTINCT o.content_type", " ORDER BY o.content_type").query(String.class).list();
    }
    public Entry avatar(UUID id) {
        return jdbc.sql(FIELDS + FROM + " AND f.id=:id AND o.purpose='AVATAR' AND o.state='READY'")
                .param("id", id).query(FileQueries::entry).optional().orElseThrow(FileError.MISSING::error);
    }
    public Optional<Entry> published(UUID id) {
        return jdbc.sql(FIELDS + FROM + " AND f.id=:id AND f.visibility='public' AND o.state='READY'")
                .param("id", id).query(FileQueries::entry).optional();
    }
    public Entry get(UUID id, Scope scope) {
        var query = scoped(scope, FROM);
        query.filter("id", "f.id=:id", id);
        return query.select(jdbc, FIELDS, "").query(FileQueries::entry).optional().orElseThrow(FileError.MISSING::error);
    }
    public record Pending(StoredObject object, String name, long size, Instant expiresAt, UUID file) {}
    public Pending direct(UUID id, UUID actor) {
        return jdbc.sql("""
                SELECT d.*,c.storage,%s
                FROM freesia.sys_file_direct d JOIN freesia.sys_file_object o ON o.id=d.object_id
                JOIN freesia.sys_file_config_revision r ON r.id=o.revision_id
                JOIN freesia.sys_file_config c ON c.id=r.config_id
                %s
                WHERE d.object_id=:id AND d.uploader_id=:actor AND o.purpose='DIRECT'
                """.formatted(StorageQueries.POSITION, StorageQueries.ACCESS)).param("id", id).param("actor", actor)
                .query((r, row) -> new Pending(new StoredObject(id, StorageQueries.location(r, row)), r.getString("name"),
                        r.getLong("expected_size"), r.getTimestamp("expires_at").toInstant(), r.getObject("file_id", UUID.class)))
                .optional().orElseThrow(FileError.MISSING::error);
    }
    private static Entry entry(ResultSet r, int row) throws SQLException {
        var file = view(r, row);
        var location = StorageQueries.location(r, row);
        return new Entry(file, new StoredObject(r.getObject("object_id", UUID.class), location));
    }
    private static FileView view(ResultSet r, int row) throws SQLException {
        UUID id = r.getObject("id", UUID.class);
        return new FileView(id, r.getObject("config_id", UUID.class), r.getInt("storage"), r.getString("name"),
                "/api/file/download?id=" + id, r.getString("content_type"), r.getLong("size_bytes"),
                r.getObject("uploader_id", UUID.class), r.getObject("organization_id", UUID.class),
                r.getTimestamp("uploaded_at").toInstant(), r.getString("visibility"), r.getString("state"));
    }
}

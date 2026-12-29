package com.freesia.system.notification.internal.template.query;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.MailInputError;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import com.freesia.system.notification.internal.template.dto.Page;
import com.freesia.system.notification.internal.template.dto.TemplateFilter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Component
public final class TemplateQueries {
    private static final String TABLE = " FROM freesia.mail_template WHERE NOT deleted";
    private static final String FIELDS = "SELECT id,name,purpose,language,subject,enabled,sort,remark,created_at,updated_at";
    private final JdbcClient db;
    private final BuiltinTemplates builtins;
    public TemplateQueries(JdbcClient db, BuiltinTemplates builtins) { this.db = db; this.builtins = builtins; }

    /** Single statement reads the entire enabled definition; never mix a subject and body from two revisions. */
    public Optional<MailTemplate> enabled(MailPurpose purpose, String language) {
        return db.sql(FIELDS + ",content" + TABLE + " AND enabled AND purpose=:p AND language=:lang")
                .param("p", purpose.name()).param("lang", language).query((rs, n) -> row(rs, true, List.of())).optional();
    }
    public MailTemplate get(UUID id) {
        if (id == null) throw new ApiException(MailInputError.INVALID_INPUT);
        return builtins.find(id).orElseGet(() -> db.sql(FIELDS + ",content,ARRAY(SELECT jsonb_array_elements_text(layer_names)) AS names"
                + TABLE + " AND id=:id").param("id", id)
                .query((rs, n) -> row(rs, true, readNames(rs))).optional().orElseThrow(() -> new ApiException(MailErrorCode.TEMPLATE_MISSING)));
    }
    public boolean nameExists(String name, UUID except) {
        var sql = db.sql("SELECT count(*)" + TABLE + " AND name=:name" + (except == null ? "" : " AND id<>:id")).param("name", name);
        if (except != null) sql = sql.param("id", except);
        return sql.query(Long.class).single() > 0;
    }
    public Page page(TemplateFilter f) {
        int page = f.page() == null ? 1 : f.page(), size = f.size() == null ? 20 : f.size();
        if (page < 1 || size < 1 || size > 100 || (f.enabled() != null && f.enabled() != 0 && f.enabled() != 1)
                || (specified(f.language()) && !BuiltinTemplates.LANGUAGES.contains(f.language()))
                || (specified(f.sendType()) && !MailPurpose.require(f.sendType()).isTemplate())
                || (specified(f.templateType()) && !Set.of("SYSTEM", "CUSTOM").contains(f.templateType())))
            throw new ApiException(MailInputError.INVALID_INPUT);
        long offset = (long) (page - 1) * size;
        var records = new ArrayList<MailTemplate>();
        long count = 0;
        if (!"SYSTEM".equals(f.templateType())) {
            var where = new StringBuilder(TABLE);
            Map<String, Object> params = new HashMap<>();
            add(where, params, "position(lower(:name) in lower(name)) > 0", "name", f.name());
            add(where, params, "purpose=:purpose", "purpose", f.sendType());
            add(where, params, "language=:language", "language", f.language());
            add(where, params, "enabled=:enabled", "enabled", f.enabled() == null ? null : f.enabled() == 1);
            add(where, params, "position(lower(:remark) in lower(remark)) > 0", "remark", f.remark());
            add(where, params, "created_at>=:c1", "c1", f.createTimeStart() == null ? null : Timestamp.from(f.createTimeStart()));
            add(where, params, "created_at<=:c2", "c2", f.createTimeEnd() == null ? null : Timestamp.from(f.createTimeEnd()));
            add(where, params, "updated_at>=:u1", "u1", f.updateTimeStart() == null ? null : Timestamp.from(f.updateTimeStart()));
            add(where, params, "updated_at<=:u2", "u2", f.updateTimeEnd() == null ? null : Timestamp.from(f.updateTimeEnd()));
            count = db.sql("SELECT count(*)" + where).params(params).query(Long.class).single();
            if (offset < count) records.addAll(db.sql(FIELDS + where + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                    .params(params).param("limit", size).param("offset", offset).query((rs, n) -> row(rs, false, List.of())).list());
        }
        // Keep built-ins after custom rows in stable purpose/language order.
        List<MailTemplate> defaults = "CUSTOM".equals(f.templateType()) ? List.of() : builtins.definitions().stream()
                .filter(t -> (!specified(f.name()) || t.name().toLowerCase(Locale.ROOT).contains(f.name().toLowerCase(Locale.ROOT)))
                        && (!specified(f.sendType()) || f.sendType().equals(t.sendType())) && (!specified(f.language()) || f.language().equals(t.language()))
                        && (f.enabled() == null || f.enabled() == t.enabled()) && !specified(f.remark())
                        && within(t.createTime(), f.createTimeStart(), f.createTimeEnd())
                        && within(t.updateTime(), f.updateTimeStart(), f.updateTimeEnd()))
                .sorted(Comparator.comparing(MailTemplate::sendType).thenComparing(MailTemplate::language)).toList();
        int from = Math.clamp(offset - count, 0, defaults.size());
        int to = Math.min(defaults.size(), from + size - records.size());
        builtins.branded(defaults.subList(from, to)).map(MailTemplate::summary).forEach(records::add);
        long total = count + defaults.size();
        return new Page(List.copyOf(records), total, page, size, Math.ceilDiv(total, size));
    }
    private static boolean within(Instant time, Instant start, Instant end) {
        return (start == null || !time.isBefore(start)) && (end == null || !time.isAfter(end));
    }
    private static boolean specified(String s) { return s != null && !s.isEmpty(); }
    private static void add(StringBuilder where, Map<String,Object> params, String condition, String key, Object value) {
        if (value == null || value instanceof String s && !specified(s)) return;
        where.append(" AND ").append(condition); params.put(key, value);
    }
    private static List<String> readNames(ResultSet rs) throws SQLException {
        var names = rs.getArray("names");
        try { return List.of((String[]) names.getArray()); }
        finally { names.free(); }
    }
    private static MailTemplate row(ResultSet rs, boolean detail, List<String> names) throws SQLException {
        return new MailTemplate(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("purpose"), rs.getString("language"), "CUSTOM",
                rs.getString("subject"), detail ? rs.getString("content") : null, rs.getBoolean("enabled") ? 1 : 0, rs.getInt("sort"), rs.getString("remark"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(), names);
    }
}

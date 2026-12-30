package com.freesia.system.notification.internal.group.query;

import com.freesia.system.notification.internal.group.dto.Group;
import com.freesia.system.notification.internal.group.dto.Option;
import com.freesia.system.notification.internal.management.dto.MailFields;
import com.freesia.system.notification.internal.management.dto.MailPage;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Sort then identity and count all non-deleted members, including disabled accounts (Velox group list). */
@Component
public class GroupQueries {
    public record Filter(Integer page, Integer size, String name, Instant createTimeStart, Instant createTimeEnd,
                         Instant updateTimeStart, Instant updateTimeEnd) {}
    private final JdbcClient jdbc;
    private static final String FIELDS="""
            SELECT g.id,g.name,g.enabled::int active,g.sort,(SELECT count(*) FROM freesia.mail_account a
                WHERE a.group_id=g.id AND NOT a.deleted) account_count,g.remark,g.created_at create_time,g.updated_at update_time
            """;
    private static final String FROM=" FROM freesia.mail_group g WHERE NOT g.deleted";
    private static final String SELECT=FIELDS+FROM;

    // The scalar count also runs for skipped rows. Keep it for small result sets.
    private static final int AGGREGATE_FROM = 10;
    private static final String PAGE_ORDER = " ORDER BY g.sort,g.id LIMIT :limit OFFSET :offset";
    private static final String PAGE_COUNTS = """
            SELECT g.id,g.name,g.enabled::int active,g.sort,coalesce(c.n,0) account_count,
                   g.remark,g.created_at create_time,g.updated_at update_time
            FROM (SELECT g.*%s) g
            LEFT JOIN (
                SELECT a.group_id,count(*) n FROM freesia.mail_account a
                WHERE NOT a.deleted GROUP BY a.group_id
            ) c ON c.group_id=g.id
            ORDER BY g.sort,g.id
            """;

    public GroupQueries(JdbcClient jdbc) { this.jdbc=jdbc; }
    public Group get(UUID id){return jdbc.sql(SELECT+" AND g.id=:id").param("id",id).query(Group.class).optional().orElseThrow(MailFields::groupMissing);}
    public List<Group> list(){return jdbc.sql(SELECT+" ORDER BY g.sort,g.id").query(Group.class).list();}
    public MailPage<Group> page(Filter input) {
        int page = input.page() == null ? 1 : input.page(), size = input.size() == null ? 20 : input.size();
        long offset = MailPage.offset(page, size);
        StringBuilder where = new StringBuilder(FROM);
        Map<String,Object> args = new HashMap<>();
        add(where,args,"name","position(lower(:name) in lower(g.name)) > 0",input.name());
        add(where,args,"cs","g.created_at>=:cs",input.createTimeStart()); add(where,args,"ce","g.created_at<=:ce",input.createTimeEnd());
        add(where,args,"us","g.updated_at>=:us",input.updateTimeStart()); add(where,args,"ue","g.updated_at<=:ue",input.updateTimeEnd());
        long total=jdbc.sql("SELECT count(*)"+where).params(args).query(Long.class).single();
        if (offset >= total) return new MailPage<>(List.of(), total, page, size);
        String pageWindow = where + PAGE_ORDER;
        String sql = Math.min(total, offset + size) < AGGREGATE_FROM
                ? FIELDS + pageWindow : PAGE_COUNTS.formatted(pageWindow);
        var rows = jdbc.sql(sql).params(args)
                .param("limit",size).param("offset",offset).query(Group.class).list();
        return new MailPage<>(rows,total,page,size);
    }
    private static void add(StringBuilder where,Map<String,Object> args,String key,String condition,Object val) {
        if(val!=null) { where.append(" AND ").append(condition); args.put(key,val instanceof Instant time ? java.sql.Timestamp.from(time) : val); }
    }
    public List<Option> options(){return jdbc.sql("SELECT id,name,enabled::int active FROM freesia.mail_group WHERE NOT deleted ORDER BY sort,id").query(Option.class).list();}
}

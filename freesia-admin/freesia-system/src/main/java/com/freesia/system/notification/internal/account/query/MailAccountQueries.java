package com.freesia.system.notification.internal.account.query;

import com.freesia.system.notification.internal.account.dto.MailAccountView;
import com.freesia.system.notification.internal.management.dto.MailFields;
import com.freesia.system.notification.internal.management.dto.MailPage;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.*;

@Component
public class MailAccountQueries {
    public record Filter(Integer page,Integer size,String name,UUID groupId,String healthStatus,Integer enabled,
                         Instant createTimeStart,Instant createTimeEnd,Instant updateTimeStart,Instant updateTimeEnd) {}
    private final JdbcClient jdbc;
    public MailAccountQueries(JdbcClient jdbc) { this.jdbc=jdbc; }
    private static final String HEALTH = "CASE WHEN h.trial_id IS NOT NULL THEN 'TRIAL' WHEN h.avoid_until>now() THEN 'AVOIDED' "
            + "WHEN h.avoid_until IS NOT NULL THEN 'TRIAL' ELSE 'NORMAL' END";
    private static final String FIELDS = """
            SELECT a.id,a.group_id,a.name,g.name group_name,(a.secret_cipher IS NOT NULL) password_set,a.username,
                a.from_address,a.from_name,a.reply_to,a.host,a.port,a.tls_mode,a.priority,a.enabled,a.remark,
                coalesce(h.fail_count,0) failures,h.avoid_until,a.created_at,a.updated_at,
            """ + HEALTH + " health_status";
    private static final String FROM = """
             FROM freesia.mail_account a JOIN freesia.mail_group g ON a.group_id=g.id
            LEFT JOIN freesia.mail_health h ON h.account_id=a.id WHERE NOT a.deleted AND NOT g.deleted
            """;
    public UUID allocateId() { return jdbc.sql("SELECT uuidv7()").query(UUID.class).single(); }
    public void requireGroup(UUID id) {
        if(id==null) throw MailFields.invalid();
        if(jdbc.sql("SELECT id FROM freesia.mail_group WHERE id=:id AND NOT deleted FOR SHARE").param("id",id).query(UUID.class).optional().isEmpty()) throw MailFields.groupMissing();
    }
    public MailAccountView get(UUID id) {
        return jdbc.sql(FIELDS+FROM+" AND a.id=:id").param("id",id).query(MailAccountQueries::view).optional().orElseThrow(MailFields::notFound);
    }
    public MailPage<MailAccountView> page(Filter input) {
        int page=input.page()==null?1:input.page(), size=input.size()==null?20:input.size(); long offset=MailPage.offset(page,size);
        if(input.enabled()!=null && input.enabled()!=0 && input.enabled()!=1 || input.healthStatus()!=null
                && !Set.of("NORMAL","AVOIDED","TRIAL").contains(input.healthStatus())) throw MailFields.invalid();
        StringBuilder where=new StringBuilder(FROM); Map<String,Object> args=new HashMap<>();
        add(where,args,"name","a.name ILIKE '%'||:name||'%'",input.name());
        add(where,args,"group","a.group_id=:group",input.groupId()); add(where,args,"health",HEALTH+"=:health",input.healthStatus());
        add(where,args,"enabled","a.enabled=:enabled",input.enabled()==null?null:input.enabled()==1);
        add(where,args,"cs","a.created_at>=:cs",input.createTimeStart()); add(where,args,"ce","a.created_at<=:ce",input.createTimeEnd());
        add(where,args,"us","a.updated_at>=:us",input.updateTimeStart()); add(where,args,"ue","a.updated_at<=:ue",input.updateTimeEnd());
        long total=jdbc.sql("SELECT count(*)"+where).params(args).query(Long.class).single();
        var rows=jdbc.sql(FIELDS+where+" ORDER BY a.priority,a.created_at,a.id LIMIT :limit OFFSET :offset").params(args)
                .param("limit",size).param("offset",offset).query(MailAccountQueries::view).list();
        return new MailPage<>(rows,total,page,size);
    }
    private static void add(StringBuilder where,Map<String,Object> args,String key,String condition,Object val) {
        if(val!=null) { where.append(" AND ").append(condition); args.put(key,val instanceof Instant time ? java.sql.Timestamp.from(time) : val); }
    }
    private static MailAccountView view(java.sql.ResultSet r,int n) throws java.sql.SQLException {
        boolean tls="TLS".equals(r.getString("tls_mode")); var until=r.getTimestamp("avoid_until");
        return new MailAccountView(r.getObject("id",UUID.class),r.getString("name"),r.getObject("group_id",UUID.class),r.getString("group_name"),r.getBoolean("password_set"),
                r.getString("username"),r.getString("from_address"),r.getString("from_name"),r.getString("reply_to"),r.getString("host"),r.getInt("port"),tls?1:0,tls?0:1,
                r.getInt("priority"),r.getBoolean("enabled")?1:0,r.getString("remark"),r.getInt("failures"),until==null?null:until.toInstant(),r.getString("health_status"),
                r.getTimestamp("created_at").toInstant(),r.getTimestamp("updated_at").toInstant());
    }
}

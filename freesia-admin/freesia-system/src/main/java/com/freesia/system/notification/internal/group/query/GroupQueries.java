package com.freesia.system.notification.internal.group.query;

import com.freesia.system.notification.internal.group.dto.Group;
import com.freesia.system.notification.internal.group.dto.Option;
import com.freesia.system.notification.internal.management.dto.MailFields;
import com.freesia.system.notification.internal.management.dto.MailPage;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.UUID;

/** Sort then identity and count all non-deleted members, including disabled accounts (Velox group list). */
@Component
public class GroupQueries {
    private final JdbcClient jdbc;
    private static final String SELECT="""
            SELECT g.id,g.name,g.enabled::int active,g.sort,(SELECT count(*) FROM freesia.mail_account a
                WHERE a.group_id=g.id AND NOT a.deleted) account_count,g.remark,g.created_at create_time,g.updated_at update_time
            FROM freesia.mail_group g WHERE NOT g.deleted
            """;
    public GroupQueries(JdbcClient jdbc) { this.jdbc=jdbc; }
    public Group get(UUID id){return jdbc.sql(SELECT+" AND g.id=:id").param("id",id).query(Group.class).optional().orElseThrow(MailFields::groupMissing);}
    public List<Group> list(){return jdbc.sql(SELECT+" ORDER BY g.sort,g.id").query(Group.class).list();}
    public MailPage<Group> page(int page,int size){
        long offset=MailPage.offset(page,size),total=jdbc.sql("SELECT count(*) FROM freesia.mail_group WHERE NOT deleted").query(Long.class).single();
        return new MailPage<>(jdbc.sql(SELECT+" ORDER BY g.sort,g.id LIMIT :size OFFSET :offset").param("size",size).param("offset",offset).query(Group.class).list(),total,page,size);
    }
    public List<Option> options(){return jdbc.sql("SELECT id,name,enabled::int active FROM freesia.mail_group WHERE NOT deleted ORDER BY sort,id").query(Option.class).list();}
}

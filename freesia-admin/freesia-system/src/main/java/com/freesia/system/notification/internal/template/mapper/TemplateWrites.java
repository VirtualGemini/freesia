package com.freesia.system.notification.internal.template.mapper;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.notification.internal.template.dto.MailTemplate;
import org.apache.ibatis.annotations.*;
import java.util.UUID;

/** Used only inside MailManagement's reauthorized write transaction (including the sibling switch and audit). */
@Mapper
public interface TemplateWrites {
    @Select(value = """
            INSERT INTO freesia.mail_template(creator_id,creator_name,name,purpose,language,subject,content,layer_names,enabled,sort,remark)
            VALUES(#{creator.id},#{creator.name},#{template.name},#{template.sendType},#{template.language},#{template.subject},
                #{template.content},CAST(#{names} AS jsonb),(#{template.enabled}=1),#{template.sort},#{template.remark}) RETURNING id
            """, affectData = true)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    UUID create(MailTemplate template, Creator creator, String names);

    @Update("""
            UPDATE freesia.mail_template SET name=#{name},subject=#{subject},content=#{content},enabled=(#{enabled}=1),
              layer_names=CASE WHEN content=#{content} THEN layer_names ELSE '[]'::jsonb END,
              sort=#{sort},remark=#{remark},updated_at=now() WHERE id=#{id} AND NOT deleted
            """)
    int change(MailTemplate template);

    @Update("""
            UPDATE freesia.mail_template SET content=#{content},layer_names=CAST(#{names} AS jsonb),updated_at=now()
            WHERE id=#{id} AND NOT deleted
            """)
    int changeContent(@Param("id") UUID id, @Param("content") String content, @Param("names") String names);

    @Update("""
            UPDATE freesia.mail_template SET enabled=false,updated_at=now()
            WHERE purpose=#{purpose} AND language=#{language} AND enabled AND NOT deleted AND id IS DISTINCT FROM #{except}
            """)
    int disableSiblings(@Param("purpose") String purpose, @Param("language") String language, @Param("except") UUID except);

    @Update("UPDATE freesia.mail_template SET enabled=#{enabled},updated_at=now() WHERE id=#{id} AND NOT deleted")
    int setEnabled(@Param("id") UUID id, @Param("enabled") boolean enabled);

    @Update("UPDATE freesia.mail_template SET deleted=true,enabled=false,updated_at=now() WHERE id=#{id} AND NOT deleted")
    int delete(UUID id);
}

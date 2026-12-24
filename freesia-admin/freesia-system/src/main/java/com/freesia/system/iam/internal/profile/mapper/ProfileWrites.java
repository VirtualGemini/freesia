package com.freesia.system.iam.internal.profile.mapper;

import com.freesia.system.iam.internal.profile.dto.ProfilePatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.UUID;

@Mapper
public interface ProfileWrites {
    @Update("UPDATE freesia.sys_account SET updated_at=now() WHERE id=#{id} AND NOT deleted")
    int touchAccount(UUID id);

    @Update("UPDATE freesia.sys_profile SET avatar_file_id=#{file} WHERE account_id=#{account}")
    int bindAvatar(UUID account, UUID file);

    @Update("""
            <script>
            UPDATE freesia.sys_profile
            <set>
                account_id=account_id,
                <if test="input.has('realName')">real_name=#{input.realName,jdbcType=VARCHAR},</if>
                <if test="input.has('nickname')">nickname=#{input.nickname,jdbcType=VARCHAR},</if>
                <if test="input.has('email')">email=#{input.email,jdbcType=VARCHAR},</if>
                <if test="input.has('phone')">phone=#{input.phone,jdbcType=VARCHAR},</if>
                <if test="input.has('gender')">gender=#{input.gender,jdbcType=INTEGER},</if>
                <if test="input.has('address')">address=#{input.address,jdbcType=VARCHAR},</if>
                <if test="input.has('introduction')">introduction=#{input.introduction,jdbcType=VARCHAR},</if>
                <if test="input.has('signature')">signature=#{input.signature,jdbcType=VARCHAR},</if>
                <if test="input.has('position')">position=#{input.position,jdbcType=VARCHAR},</if>
                <if test="input.has('company')">company=#{input.company,jdbcType=VARCHAR},</if>
                <if test="input.has('tags')">tags=CAST(#{tags} AS jsonb),</if>
            </set>
            WHERE account_id=#{id}
            </script>
            """)
    int update(@Param("id") UUID accountId, @Param("input") ProfilePatch input, @Param("tags") String tags);

    @Update("""
            UPDATE freesia.sys_profile SET time_zone=#{timeZone,jdbcType=VARCHAR}
            WHERE account_id=#{id}
            """)
    int changeTimeZone(@Param("id") UUID accountId, @Param("timeZone") String timeZone);
}

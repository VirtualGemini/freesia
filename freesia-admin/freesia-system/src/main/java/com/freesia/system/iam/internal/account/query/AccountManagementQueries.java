package com.freesia.system.iam.internal.account.query;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.PageResult;
import com.freesia.system.iam.internal.account.dto.*;
import com.freesia.system.iam.internal.authorization.dto.DataRange;
import com.freesia.system.iam.internal.authorization.query.AuthorizationQueries;
import com.freesia.system.iam.internal.session.dto.PresenceAccount;
import com.freesia.system.iam.internal.session.service.SessionActivity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Gatherers;

@Component
public class AccountManagementQueries {
    private static final int BATCH_SIZE = 128;
    private static final String ORDER = " ORDER BY a.created_at DESC,a.id DESC";
    private final JdbcClient jdbc;
    private final AuthorizationQueries authorization;
    private final SessionActivity activity;
    public AccountManagementQueries(JdbcClient jdbc, AuthorizationQueries authorization, SessionActivity activity) {
        this.activity = activity;
        this.jdbc = jdbc; this.authorization = authorization;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<ManagedAccount> list(UUID actor, String username, String email, String remark, String status,
            String activeStatus, long current, long size, java.time.Instant createdAfter, java.time.Instant createdBefore,
            java.time.Instant updatedAfter, java.time.Instant updatedBefore) {
        if (!List.of("", "1", "2", "3").contains(status)) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        if (!SessionActivity.validFilter(activeStatus)) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        DataRange range=authorization.rights(actor).range("system:account:query");
        Map<String,Object> params=new HashMap<>();
        params.put("actor", actor); params.put("username", "%"+username+"%"); params.put("email", "%"+email+"%");
        params.put("remark", "%"+remark+"%"); params.put("status", status);
        String condition = """
                FROM freesia.sys_account a LEFT JOIN freesia.sys_profile p ON p.account_id=a.id
                LEFT JOIN freesia.sys_organization o ON o.id=a.organization_id
                WHERE NOT a.deleted AND a.username ILIKE :username AND coalesce(p.email,'') ILIKE :email
                AND coalesce(a.remark,'') ILIKE :remark AND (:status='' OR CASE WHEN NOT a.enabled THEN '2' WHEN a.abnormal THEN '3' ELSE '1' END=:status)
                """+where(range,params);
        if(createdAfter!=null){condition+=" AND a.created_at>=:createdAfter";params.put("createdAfter",java.time.OffsetDateTime.ofInstant(createdAfter,java.time.ZoneOffset.UTC));}
        if(createdBefore!=null){condition+=" AND a.created_at<=:createdBefore";params.put("createdBefore",java.time.OffsetDateTime.ofInstant(createdBefore,java.time.ZoneOffset.UTC));}
        if(updatedAfter!=null){condition+=" AND a.updated_at>=:updatedAfter";params.put("updatedAfter",java.time.OffsetDateTime.ofInstant(updatedAfter,java.time.ZoneOffset.UTC));}
        if(updatedBefore!=null){condition+=" AND a.updated_at<=:updatedBefore";params.put("updatedBefore",java.time.OffsetDateTime.ofInstant(updatedBefore,java.time.ZoneOffset.UTC));}
        long page=Math.clamp(current,1,10000),limit=Math.clamp(size,1,100);
        var selection = selectPage(condition, params, activeStatus, (page - 1) * limit, limit);
        var statuses = selection.statuses();
        if (statuses.isEmpty()) return new PageResult<>(List.of(), page, limit, selection.total());
        params.put("ids", statuses.keySet());
        var rows=jdbc.sql("""
                SELECT a.id,a.username,a.remark,a.organization_id,a.enabled,a.abnormal,a.created_at,a.updated_at,
                p.nickname,p.email,p.phone,p.avatar_file_id,o.name organization_name,
                EXISTS(SELECT 1 FROM freesia.sys_bootstrap b WHERE b.account_id=a.id) OR
                EXISTS(SELECT 1 FROM freesia.sys_account_role ar JOIN freesia.sys_role r ON r.id=ar.role_id
                       WHERE ar.account_id=a.id AND r.role_code='R_SUPER') protected_account
                """ + condition + " AND a.id IN (:ids)" + ORDER)
                .params(params).query((rs,row) -> {
                    return new ManagedAccount(rs.getObject("id",UUID.class),rs.getString("username"),rs.getString("remark"),
                            rs.getObject("organization_id",UUID.class),rs.getString("organization_name"),rs.getString("email"),rs.getString("nickname"),
                            AccountQueries.avatar(rs.getObject("id", UUID.class), rs.getObject("avatar_file_id", UUID.class)),
                            rs.getBoolean("enabled")?(rs.getBoolean("abnormal")?"3":"1"):"2",statuses.get(rs.getObject("id",UUID.class)),rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("updated_at").toInstant(),rs.getBoolean("protected_account"));
                }).list();
        return new PageResult<>(rows, page, limit, selection.total());
    }

    private record Selection(Map<UUID, String> statuses, long total) {}

    // Only scan the authorized IDs and session generations. Keep the profile query bounded to one page.
    private Selection selectPage(String condition, Map<String, Object> params, String filter, long offset, long limit) {
        String sql = "SELECT a.id,a.enabled,a.session_version " + condition + ORDER;
        var asOf = activity.now();
        if (filter.isEmpty()) {
            long total = jdbc.sql("SELECT count(*) " + condition).params(params).query(Long.class).single();
            var page = jdbc.sql(sql + " LIMIT :size OFFSET :offset").params(params).param("size", limit).param("offset", offset)
                    .query(AccountManagementQueries::candidate).list();
            return new Selection(activity.statuses(page, asOf), total);
        }
        var page = new HashMap<UUID, String>();
        long total = 0;
        try (var matches = jdbc.sql(sql).params(params).withFetchSize(BATCH_SIZE).query(AccountManagementQueries::candidate).stream()) {
            var batches = matches.gather(Gatherers.windowFixed(BATCH_SIZE)).iterator();
            while (batches.hasNext()) {
                var candidates = batches.next();
                var statuses = activity.statuses(candidates, asOf);
                for (var account : candidates) {
                    if (!filter.equals(statuses.get(account.id()))) continue;
                    if (total >= offset && page.size() < limit) page.put(account.id(), filter);
                    total++;
                }
            }
        }
        return new Selection(page, total);
    }

    private static PresenceAccount candidate(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new PresenceAccount(row.getObject("id", UUID.class), row.getBoolean("enabled"), row.getLong("session_version"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AccountDetailCard detail(UUID actor, UUID id) {
        authorization.account(actor,"system:account:query",id);
        var roles=jdbc.sql("""
                SELECT r.id,r.role_code,r.role_name FROM freesia.sys_account_role ar JOIN freesia.sys_role r ON r.id=ar.role_id
                WHERE ar.account_id=:id AND NOT r.deleted ORDER BY r.role_code
                """).param("id",id).query((rs,n)->new AccountDetailCard.AssignedRole(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3))).list();
        return jdbc.sql("""
                SELECT a.id,a.username,a.remark,a.organization_id,a.enabled,a.abnormal,a.created_at,a.updated_at,
                p.nickname,p.email,p.phone,p.avatar_file_id,o.name organization_name,
                a.session_version,sec.security_email,sec.email_verified_at,sec.email_login_verified_at,
                COALESCE(sec.email_mfa,false) email_mfa,sec.binding_id
                FROM freesia.sys_account a
                LEFT JOIN freesia.sys_account_security sec ON sec.account_id=a.id
                LEFT JOIN freesia.sys_profile p ON p.account_id=a.id
                LEFT JOIN freesia.sys_organization o ON o.id=a.organization_id WHERE a.id=:id AND NOT a.deleted
                """).param("id",id).query((rs,n)->{
                    var activeStatus = activity.statuses(List.of(candidate(rs, n)), activity.now()).get(id);
                    var snapshot=new AccountDetailCard.Snapshot(id,rs.getString("username"),rs.getString("nickname"),rs.getString("remark"),
                            rs.getObject("organization_id",UUID.class),rs.getString("organization_name"),
                            AccountQueries.avatar(id,rs.getObject("avatar_file_id",UUID.class)),rs.getBoolean("enabled")?(rs.getBoolean("abnormal")?"3":"1"):"2",activeStatus,
                            rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("updated_at").toInstant(),roles,
                            roles.stream().map(AccountDetailCard.AssignedRole::roleCode).toList(),false);
                    var profile=new AccountDetailCard.Profile(rs.getString("nickname"),rs.getString("email"),rs.getString("phone"),List.of());
                    var verified=rs.getTimestamp("email_verified_at");
                    var methods=rs.getTimestamp("email_login_verified_at")!=null && verified!=null ? List.of("password","email_code") : List.of("password");
                    var security=new AccountDetailCard.Security(rs.getString("security_email"),verified==null?null:verified.toInstant(),
                            rs.getBoolean("email_mfa"),rs.getObject("binding_id")!=null,methods,List.of(),List.of("password","email_code"));
                    return new AccountDetailCard(snapshot,profile,snapshot,security,List.of());
                }).optional().orElseThrow(()->new ApiException(CommonErrorCode.NOT_FOUND));
    }
    public VisibleRoleMembers members(UUID actor, UUID role) {
        DataRange range=authorization.rights(actor).range("system:account:query");
        var params=new HashMap<String,Object>();params.put("actor",actor);params.put("role",role);
        var members=jdbc.sql("""
                SELECT a.id,a.username,p.nickname FROM freesia.sys_account a LEFT JOIN freesia.sys_profile p ON p.account_id=a.id JOIN freesia.sys_account_role ar ON ar.account_id=a.id
                WHERE ar.role_id=:role AND NOT a.deleted
                """+where(range,params)+" ORDER BY a.username,a.id").params(params)
                .query((rs,n)->new VisibleRoleMembers.Member(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3))).list();
        return new VisibleRoleMembers(members,members.size());
    }
    private static String where(DataRange range,Map<String,Object> params) {
        if(range.all())return "";
        String self=range.self()?"a.id=:actor":"false";
        if(range.organizationIds().isEmpty())return " AND ("+self+")";
        params.put("scopeOrganizations",range.organizationIds());
        return " AND ("+self+" OR a.organization_id IN (:scopeOrganizations))";
    }
}

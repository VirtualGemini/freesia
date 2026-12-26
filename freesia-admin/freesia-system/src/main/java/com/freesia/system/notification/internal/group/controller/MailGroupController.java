package com.freesia.system.notification.internal.group.controller;

import com.freesia.common.error.ApiException;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.notification.internal.group.dto.Group;
import com.freesia.system.notification.internal.group.dto.Option;
import com.freesia.system.notification.internal.group.mapper.GroupWrites;
import com.freesia.system.notification.internal.group.query.GroupQueries;
import com.freesia.system.notification.internal.management.dto.*;
import com.freesia.system.notification.internal.management.service.MailManagement;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.MDC;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.freesia.system.notification.internal.management.dto.MailFields.*;

@RestController
@Tag(name = "notification.message.openapi.mail-group.tag")
@RequireAuthenticated
@RequestMapping("/api/mail-group")
class MailGroupController {
    private static final String PERM="system:mail-group:";
    private final MailManagement access;
    private final GroupQueries groups;
    private final GroupWrites writes;
    MailGroupController(MailManagement access,GroupQueries groups,GroupWrites writes){this.access=access;this.groups=groups;this.writes=writes;}
    @Schema(name = "MailGroupInput")
    public record Input(UUID id,String name,Object active,Object sort,String remark) {}
    @Operation(summary = "notification.message.openapi.mail-group.options")
    @GetMapping("/options") R<List<Option>> options(@RequestHeader("Authorization") String token,@RequestParam String operation){
        String permission = switch (operation) {
            case "create" -> "system:mail-account:create";
            case "update" -> "system:mail-account:update";
            default -> throw invalid();
        };
        return R.ok(access.read(access.actor(token), permission, groups::options));
    }
    @Operation(summary = "notification.message.openapi.mail-group.list")
    @GetMapping("/list") R<List<Group>> list(@RequestHeader("Authorization") String token){return R.ok(access.read(access.actor(token),PERM+"query",groups::list));}
    @Operation(summary = "notification.message.openapi.mail-group.get")
    @GetMapping("/get") R<Group> get(@RequestHeader("Authorization") String token,@RequestParam UUID id){return R.ok(access.read(access.actor(token),PERM+"query",()->groups.get(id)));}
    @Operation(summary = "notification.message.openapi.mail-group.page")
    @GetMapping("/page") R<MailPage<Group>> page(@RequestHeader("Authorization") String token,@ParameterObject @ModelAttribute GroupQueries.Filter filter){
        return R.ok(access.read(access.actor(token),PERM+"query",()->groups.page(filter)));
    }
    @Operation(summary = "notification.message.openapi.mail-group.create")
    @PostMapping("/create") R<UUID> create(@RequestHeader("Authorization") String token,@RequestBody Input in){
        var actor = access.actor(token);
        return R.ok(access.write(actor,PERM+"create","MAIL_GROUP",null,MDC.get("traceId"),()->{
            if (in.id() != null) throw invalid();
            return writes.create(text(in.name(),120,true), integer(in.active(),1,0,1) == 1,
                    integer(in.sort(),0,Integer.MIN_VALUE,Integer.MAX_VALUE), text(in.remark(),500,false), access.creator(actor));
        }));
    }
    @Operation(summary = "notification.message.openapi.mail-group.edit")
    @PutMapping("/update") R<Boolean> edit(@RequestHeader("Authorization") String token,@RequestBody Input in){
        var actor=access.actor(token);
        return R.ok(access.write(actor,PERM+"update","MAIL_GROUP",Objects.toString(in.id(),null),MDC.get("traceId"),()->{
            if(in.id()==null)throw invalid();var old=groups.get(in.id());int active=integer(in.active(),old.active(),0,1);
            if (active != old.active()) access.require(actor, PERM+"enable");
            writes.edit(in.id(),text(in.name(),120,true),active==1,integer(in.sort(),old.sort(),Integer.MIN_VALUE,Integer.MAX_VALUE),text(in.remark(),500,false));
            if(active!=old.active())writes.fenceAccounts(in.id());return true;
        }));
    }
    @Operation(summary = "notification.message.openapi.mail-group.enable")
    @PutMapping("/update-enabled") R<Boolean> enable(@RequestHeader("Authorization") String token, @RequestParam UUID id, @RequestParam int active) {
        return R.ok(access.write(access.actor(token), PERM+"enable", "MAIL_GROUP", id.toString(), MDC.get("traceId"), () -> {
            int value=integer(active,0,0,1);
            if (groups.get(id).active()!=value) { writes.enable(id,value==1); writes.fenceAccounts(id); }
            return true;
        }));
    }
    @Operation(summary = "notification.message.openapi.mail-group.delete")
    @DeleteMapping("/delete") R<Boolean> delete(@RequestHeader("Authorization") String token,@RequestParam UUID id){return deleteBatch(token,List.of(id));}
    @Operation(summary = "notification.message.openapi.mail-group.delete-batch")
    @DeleteMapping("/delete-batch") R<Boolean> deleteBatch(@RequestHeader("Authorization") String token,@RequestParam List<UUID> ids){
        var batch=ids(ids);return R.ok(access.write(access.actor(token),PERM+"delete","MAIL_GROUP",batch.size()==1?batch.getFirst().toString():null,MDC.get("traceId"),()->{
            for(var id:batch){ if(groups.get(id).accountCount()>0)throw new ApiException(MailErrorCode.GROUP_REFERENCED); }
            for(var id:batch){ if(writes.delete(id)!=1)throw groupMissing(); }return true;
        }));
    }
}

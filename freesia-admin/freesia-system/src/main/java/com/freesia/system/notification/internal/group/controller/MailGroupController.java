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
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.freesia.system.notification.internal.management.dto.MailFields.*;

@RestController
@RequireAuthenticated
@RequestMapping("/api/mail-group")
class MailGroupController {
    private static final String PERM="system:mail-group:";
    private final MailManagement access;
    private final GroupQueries groups;
    private final GroupWrites writes;
    MailGroupController(MailManagement access,GroupQueries groups,GroupWrites writes){this.access=access;this.groups=groups;this.writes=writes;}
    public record Input(UUID id,String name,Object active,Object sort,String remark) {}
    @GetMapping("/options") R<List<Option>> options(@RequestHeader("Authorization") String token,@RequestParam String operation){
        if(!Set.of("create","update").contains(operation))throw invalid();
        return R.ok(access.read(access.actor(token),"system:mail-account:"+operation,groups::options));
    }
    @GetMapping("/list") R<List<Group>> list(@RequestHeader("Authorization") String token){return R.ok(access.read(access.actor(token),PERM+"query",groups::list));}
    @GetMapping("/get") R<Group> get(@RequestHeader("Authorization") String token,@RequestParam UUID id){return R.ok(access.read(access.actor(token),PERM+"query",()->groups.get(id)));}
    @GetMapping("/page") R<MailPage<Group>> page(@RequestHeader("Authorization") String token,@RequestParam(defaultValue="1")int page,@RequestParam(defaultValue="20")int size){
        return R.ok(access.read(access.actor(token),PERM+"query",()->groups.page(page,size)));
    }
    @PostMapping("/create") R<UUID> create(@RequestHeader("Authorization") String token,@RequestBody Input in){
        return R.ok(access.write(access.actor(token),PERM+"create","MAIL_GROUP",null,MDC.get("traceId"),()->{
            if(in.id()!=null)throw invalid();return writes.create(text(in.name(),120,true),integer(in.active(),1,0,1)==1,integer(in.sort(),0,Integer.MIN_VALUE,Integer.MAX_VALUE),text(in.remark(),500,false));
        }));
    }
    @PutMapping("/update") R<Boolean> edit(@RequestHeader("Authorization") String token,@RequestBody Input in){
        var actor=access.actor(token);
        return R.ok(access.write(actor,PERM+"update","MAIL_GROUP",Objects.toString(in.id(),null),MDC.get("traceId"),()->{
            if(in.id()==null)throw invalid();var old=groups.get(in.id());int active=integer(in.active(),old.active(),0,1);
            if (active != old.active()) access.require(actor, PERM+"enable");
            writes.edit(in.id(),text(in.name(),120,true),active==1,integer(in.sort(),old.sort(),Integer.MIN_VALUE,Integer.MAX_VALUE),text(in.remark(),500,false));
            if(active!=old.active())writes.fenceAccounts(in.id());return true;
        }));
    }
    @PutMapping("/update-enabled") R<Boolean> enable(@RequestHeader("Authorization") String token, @RequestParam UUID id, @RequestParam int active) {
        return R.ok(access.write(access.actor(token), PERM+"enable", "MAIL_GROUP", id.toString(), MDC.get("traceId"), () -> {
            int value=integer(active,0,0,1);
            if (groups.get(id).active()!=value) { writes.enable(id,value==1); writes.fenceAccounts(id); }
            return true;
        }));
    }
    @DeleteMapping("/delete") R<Boolean> delete(@RequestHeader("Authorization") String token,@RequestParam UUID id){return deleteBatch(token,List.of(id));}
    @DeleteMapping("/delete-batch") R<Boolean> deleteBatch(@RequestHeader("Authorization") String token,@RequestParam List<UUID> ids){
        var batch=ids(ids);return R.ok(access.write(access.actor(token),PERM+"delete","MAIL_GROUP",batch.size()==1?batch.getFirst().toString():null,MDC.get("traceId"),()->{
            for(var id:batch){ if(groups.get(id).accountCount()>0)throw new ApiException(MailErrorCode.GROUP_REFERENCED); }
            for(var id:batch){ if(writes.delete(id)!=1)throw groupMissing(); }return true;
        }));
    }
}

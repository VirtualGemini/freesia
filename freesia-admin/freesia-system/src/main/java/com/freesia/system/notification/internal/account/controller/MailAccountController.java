package com.freesia.system.notification.internal.account.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.framework.web.servlet.ClientIpResolver;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.internal.account.dto.*;
import com.freesia.system.notification.internal.account.query.MailAccountQueries;
import com.freesia.system.notification.internal.account.service.SaveMailAccount;
import com.freesia.system.notification.internal.management.dto.MailPage;
import com.freesia.system.notification.internal.management.service.MailManagement;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.freesia.system.notification.internal.account.service.SaveMailAccount.PERM;

@RestController
@RequireAuthenticated
@RequestMapping("/api/mail-account")
class MailAccountController {
    private final MailManagement access;
    private final MailAccountQueries query;
    private final SaveMailAccount commands;
    private final MailSender sender;
    private final ClientIpResolver origins;
    MailAccountController(MailManagement access, MailAccountQueries query, SaveMailAccount commands, MailSender sender, ClientIpResolver origins) {
        this.access=access; this.query=query; this.commands=commands; this.sender=sender; this.origins=origins;
    }
    @GetMapping("/providers") R<List<Provider>> providers(@RequestHeader("Authorization") String token) {
        return R.ok(access.readAny(access.actor(token),List.of(PERM+"create",PERM+"update",PERM+"query"),()->Provider.KNOWN));
    }
    @GetMapping("/page") R<MailPage<MailAccountView>> page(@RequestHeader("Authorization") String token,@ModelAttribute MailAccountQueries.Filter filter) {
        return R.ok(access.read(access.actor(token),PERM+"query",()->query.page(filter)));
    }
    @GetMapping("/get") R<MailAccountView> get(@RequestHeader("Authorization") String token,@RequestParam UUID id) {
        return R.ok(access.read(access.actor(token),PERM+"query",()->query.get(id)));
    }
    @PostMapping("/create") R<UUID> create(@RequestHeader("Authorization") String token,@RequestBody AccountCommand input) {
        return R.ok(commands.save(access.actor(token),input,true,MDC.get("traceId")));
    }
    @PutMapping("/update") R<Boolean> edit(@RequestHeader("Authorization") String token,@RequestBody AccountCommand input) {
        commands.save(access.actor(token),input,false,MDC.get("traceId")); return R.ok(true);
    }
    @PutMapping("/update-enabled") R<Boolean> enabled(@RequestHeader("Authorization") String token,@RequestParam UUID id,@RequestParam int enabled) {
        return R.ok(commands.enabled(access.actor(token),id,enabled,MDC.get("traceId")));
    }
    @DeleteMapping("/delete") R<Boolean> delete(@RequestHeader("Authorization") String token,@RequestParam UUID id) {
        return R.ok(commands.delete(access.actor(token),List.of(id),MDC.get("traceId")));
    }
    @DeleteMapping("/delete-batch") R<Boolean> deleteBatch(@RequestHeader("Authorization") String token,@RequestParam List<UUID> ids) {
        return R.ok(commands.delete(access.actor(token),ids,MDC.get("traceId")));
    }
    record TestInput(UUID id,String toEmail,String language) { @Override public String toString(){return "TestInput[redacted]";} }
    @PostMapping("/test") R<MailResult> test(@RequestHeader("Authorization") String token,@RequestBody TestInput input,HttpServletRequest request) {
        var actor=access.actor(token);
        access.read(actor,PERM+"test",()->query.get(input.id())); // close permission / existence transaction before external I/O
        return R.ok(sender.test(input.id(),input.toEmail(),input.language(),new MailSource(actor,origins.resolve(request),MDC.get("traceId"))));
    }
}

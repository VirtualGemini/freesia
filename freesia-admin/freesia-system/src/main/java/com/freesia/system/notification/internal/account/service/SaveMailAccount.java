package com.freesia.system.notification.internal.account.service;

import com.freesia.system.notification.internal.account.dto.*;
import com.freesia.system.notification.internal.account.mapper.MailAccountWrites;
import com.freesia.system.notification.internal.account.query.MailAccountQueries;
import com.freesia.system.notification.internal.account.query.MailAccounts;
import com.freesia.system.notification.internal.credential.service.MailCredentials;
import com.freesia.system.notification.internal.management.service.MailManagement;
import jakarta.mail.internet.*;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.freesia.system.notification.internal.management.dto.MailFields.*;

/** Adapts the Velox account command, group checks and provider defaults to encrypted, version-fenced configuration. */
@Component
public final class SaveMailAccount {
    public static final String PERM="system:mail-account:";
    private final MailManagement management;
    private final MailAccountQueries query;
    private final MailAccounts accounts;
    private final MailAccountWrites writes;
    private final MailCredentials credentials;
    public SaveMailAccount(MailManagement management,MailAccountQueries query,MailAccounts accounts,MailAccountWrites writes,MailCredentials credentials) {
        this.management=management; this.query=query; this.accounts=accounts; this.writes=writes; this.credentials=credentials;
    }
    public UUID save(UUID actor, AccountCommand in, boolean create, String trace) {
        String permission = create ? PERM + "create" : PERM + "update";
        return management.write(actor,permission,"MAIL_ACCOUNT",in.id()==null?null:in.id().toString(),trace,()->{
            if(create!=(in.id()==null)) throw invalid();
            UUID id=create?query.allocateId():in.id();
            SenderAccount old=create?null:requireAccount(id);
            query.requireGroup(in.groupId());
            int enabled=integer(in.enabled(),create || old.enabled()?1:0,0,1);
            if(!create && (enabled==1)!=old.enabled()) management.require(actor,PERM+"enable");
            int ssl=integer(in.sslEnabled(),-1,0,1), start=integer(in.starttls(),-1,0,1);
            if(ssl<0 || start<0 || ssl+start!=1 || in.port()==null) throw invalid();
            var host=text(in.host(),255,true);
            if (!host.matches("[A-Za-z0-9.:-]+")) throw invalid();
            if (host.contains(":")) {
                try { java.net.InetAddress.ofLiteral(host); } catch (IllegalArgumentException malformed) { throw invalid(); }
            }
            String from=address(in.fromAddress()); String reply=in.replyTo()==null || in.replyTo().isEmpty()?null:address(in.replyTo());
            String username=text(in.username(),320,true), name=text(in.name(),120,true), display=text(in.fromName(),120,false), remark=text(in.remark(),500,false);
            int port=integer(in.port(),0,1,65535), priority=integer(in.priority(),old==null?100:old.priority(),0,9999);
            boolean replace=in.password()!=null && !in.password().isEmpty();
            if(create && !replace || replace && in.password().length()>8192) throw invalid();
            String tlsMode=ssl==1?"TLS":"STARTTLS";
            if (!create && !replace && (!host.equalsIgnoreCase(old.host()) || port!=old.port()
                    || !tlsMode.equals(old.tlsMode()) || !username.equals(old.username()))) {
                throw new com.freesia.common.error.ApiException(com.freesia.system.notification.internal.management.dto.MailErrorCode.ENDPOINT_CREDENTIAL_REQUIRED);
            }
            var sealed=replace?credentials.encrypt(id,in.password()):new MailCredentials.Sealed(old.secretKeyVersion(),old.secretCipher());
            var a=new SenderAccount(id,in.groupId(),name,username,sealed.cipher(),sealed.version(),from,display,reply,host,port,
                    tlsMode,priority,enabled==1,true,1,null);
            if((create?writes.create(a,remark,management.creator(actor)):writes.change(a,remark))!=1) throw notFound();
            writes.fence(id);
            return id;
        });
    }
    public boolean enabled(UUID actor,UUID id,int value,String trace) {
        return management.write(actor,PERM+"enable","MAIL_ACCOUNT",id.toString(),trace,()->{
            integer(value,0,0,1); var a=requireAccount(id);
            if(a.enabled()!=(value==1)) { writes.enable(id,value==1); writes.fence(id); } return true;
        });
    }
    public boolean delete(UUID actor,List<UUID> input,String trace) {
        var ids=ids(input);
        return management.write(actor,PERM+"delete","MAIL_ACCOUNT",ids.size()==1?ids.getFirst().toString():null,trace,()->{
            for(var id:ids){ if(writes.delete(id)!=1) throw notFound(); writes.fence(id); } return true;
        });
    }
    private SenderAccount requireAccount(UUID id) { var account=accounts.getForAttempt(id,true); if(account==null) throw notFound(); return account; }
    private static String address(String input) {
        if(input==null || input.chars().anyMatch(c->c<32 || c>126)) throw invalid();
        String raw=input.trim(); int at=raw.lastIndexOf('@');
        if(at<1 || at>64 || raw.length()>254 || at+1==raw.length()) throw invalid();
        try { var a=new InternetAddress(raw,true); a.validate(); if(a.isGroup() || a.getPersonal()!=null || !raw.equals(a.getAddress())) throw invalid(); }
        catch(AddressException e){throw invalid();}
        return raw.substring(0,at+1)+raw.substring(at+1).toLowerCase(Locale.ROOT);
    }
}

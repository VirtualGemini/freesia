package com.freesia.system.brand.internal.settings.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.framework.security.AuthenticatedSessionSource;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.audit.api.*;
import com.freesia.system.brand.internal.settings.dto.BrandChange;
import com.freesia.system.brand.internal.settings.dto.BrandSettings;
import com.freesia.system.brand.internal.settings.mapper.BrandWrites;
import com.freesia.system.brand.internal.settings.query.BrandQueries;
import com.freesia.system.file.api.PublicImages;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.*;

@Service
public final class BrandService {
    public static final String READ = "settings:brand:query";
    public static final String EDIT = "settings:brand:update";
    private final BrandQueries queries;
    private final BrandWrites writes;
    private final PublicImages images;
    private final JsonMapper json;
    private final GlobalResourceAccess grants;
    private final AuthenticatedSessionSource sessions;
    private final OperationAudits audits;
    private final OperationTransactions commands;
    private final AuditAuthority authority;
    private final TransactionTemplate transaction;

    public BrandService(BrandQueries queries, BrandWrites writes, PublicImages images, JsonMapper json,
                        GlobalResourceAccess grants, AuthenticatedSessionSource sessions, OperationAudits audits,
                        OperationTransactions commands, AuditAuthority authority, PlatformTransactionManager manager) {
        this.queries = queries;
        this.writes = writes;
        this.images = images;
        this.json = json;
        this.grants = grants;
        this.sessions = sessions;
        this.audits = audits;
        this.commands = commands;
        this.authority = authority;
        this.transaction = new TransactionTemplate(manager);
    }

    public BrandSettings configured(String token) {
        return transaction.execute(status -> {
            grants.stabilizeGrants();
            grants.requirePermission(sessions.authenticate(token, false), READ);
            return queries.current();
        });
    }

    public BrandSettings save(String token, BrandChange change) {
        UUID actor = sessions.authenticate(token, false);
        String trace = MDC.get("traceId");
        return commands.execute(transaction, EDIT, command -> {
            grants.stabilizeGrants();
            if (!actor.equals(sessions.authenticate(token, false))) throw new ApiException(CommonErrorCode.FORBIDDEN);
            grants.requirePermission(actor, EDIT);
            var current = queries.current();
            if (change.revision() == null || change.fields() == null || change.images() == null) throw BrandChange.invalid();
            if (current.revision() != change.revision()) throw new ApiException(CommonErrorCode.CONFLICT);
            var values = new HashMap<>(current.values());
            change.fields().forEach((key, value) -> BrandChange.apply(values, key, value));
            if (!change.images().isEmpty()) applyImages(change.images(), values, Creator.forActor(authority, actor));
            if (writes.save(current.revision(), json.writeValueAsString(values)) != 1)
                throw new ApiException(CommonErrorCode.CONFLICT);
            audits.inTransaction(new OperationAudit(actor, EDIT, "brand", "global", true, "OK", trace,
                    Instant.now(), command, null));
            return queries.current();
        }, failure -> {
            audits.failureIndependently(new OperationAudit(actor, EDIT, "brand", "global", false,
                    OperationAudit.failure(failure), trace, Instant.now()));
            return failure;
        });
    }

    private void applyImages(Map<String, String> changes, Map<String, String> values, Creator creator) {
        // Consistent row order even if two editors submit the same revision in different orders.
        for (var entry : new TreeMap<>(changes).entrySet()) {
            String value = entry.getValue();
            if (value == null || value.length() > 699052) throw BrandChange.invalid();
            try {
                var slot = PublicImages.Slot.valueOf(entry.getKey());
                if (value.isEmpty()) {
                    images.clear(slot);
                    values.remove(slot.name());
                } else {
                    var id = images.replace(slot, Base64.getDecoder().decode(value), creator);
                    values.put(slot.name(), id.toString());
                }
            } catch (IllegalArgumentException malformed) { throw BrandChange.invalid(); }
        }
    }
}

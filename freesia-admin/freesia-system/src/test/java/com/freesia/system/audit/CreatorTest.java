package com.freesia.system.audit;

import com.freesia.framework.security.DataRange;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.system.audit.api.Creator;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CreatorTest {
    @Test void nonWebWritesRequireTheVerifiedActorsOwnSnapshot() {
        var actor = UUID.randomUUID();
        var authority = new Authority(new AuditAuthority.Subject(actor, "editor", null, null));
        assertEquals(new Creator(actor, "editor"), Creator.forActor(authority, actor));
        assertThrows(IllegalArgumentException.class, () -> Creator.forActor(authority, null));
        assertThrows(IllegalStateException.class, () -> Creator.forActor(authority, UUID.randomUUID()));
        assertThrows(IllegalStateException.class, () -> Creator.forActor(new Authority(null), actor));
        var missing = new Authority(new AuditAuthority.Subject(actor, null, null, null));
        assertThrows(IllegalStateException.class, () -> Creator.forActor(missing, actor));
    }

    private record Authority(AuditAuthority.Subject subject) implements AuditAuthority {
        public Subject snapshot(UUID accountId) { return subject; }
        public DataRange require(UUID actor, String permission) { throw new AssertionError(); }
        public Optional<String> timeZone(UUID accountId) { throw new AssertionError(); }
    }
}

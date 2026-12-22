package com.freesia.framework.security;

import com.freesia.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class DataRangeTest {
    private final UUID actor = UUID.randomUUID();
    private final UUID org = UUID.randomUUID();
    private final DataRange self = new DataRange(actor, false, true, Set.of());

    @Test void rowChecksAndSqlUseTheSameUnion() {
        var range = self.union(new DataRange(actor, false, false, Set.of(org)));
        range.require(actor, null);
        range.require(null, org);
        assertThatThrownBy(() -> range.require(UUID.randomUUID(), null)).isInstanceOf(ApiException.class);
        var args = new HashMap<String, Object>();
        assertThat(range.predicate("a.id", "a.org_id", args))
                .isEqualTo("(a.id = :scopeActor OR a.org_id IN (:scopeOrganizations))");
        assertThat(args).containsEntry("scopeActor", actor).containsEntry("scopeOrganizations", Set.of(org));
        assertThat(range.union(DataRange.global(actor)).allows(null, null)).isTrue();
    }

    @Test void emptyScopeMatchesNothingAndInvalidBindingsAreRejected() {
        var empty = new DataRange(actor, false, false, Set.of());
        var args = new HashMap<String, Object>();
        assertThat(empty.predicate("owner_id", "org_id", args)).isEqualTo("FALSE");
        assertThat(empty.allows(actor, org)).isFalse();
        assertThatThrownBy(() -> self.union(DataRange.global(UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> self.predicate("id OR TRUE", "org_id", args))
                .isInstanceOf(IllegalArgumentException.class);
        args.put("scopeActor", null);
        assertThatThrownBy(() -> self.predicate("owner_id", "org_id", args))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

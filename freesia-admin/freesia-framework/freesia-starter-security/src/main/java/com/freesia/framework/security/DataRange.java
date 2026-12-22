package com.freesia.framework.security;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;

import java.util.*;
import java.util.regex.Pattern;

/** A resolved range for one actor and one function. An empty range matches nothing. */
public record DataRange(UUID actor, boolean all, boolean self, Set<UUID> organizationIds) {
    private static final Pattern COLUMN = Pattern.compile("[a-zA-Z_][a-zA-Z_0-9]*(?:\\.[a-zA-Z_][a-zA-Z_0-9]*)?");

    public DataRange {
        Objects.requireNonNull(actor);
        organizationIds = Set.copyOf(organizationIds);
    }

    public static DataRange global(UUID actor) { return new DataRange(actor, true, false, Set.of()); }

    public DataRange union(DataRange other) {
        if (!actor.equals(other.actor)) throw new IllegalArgumentException("Cannot combine different actors");
        if (all || other.all) return global(actor);
        var ids = new HashSet<>(organizationIds);
        ids.addAll(other.organizationIds);
        return new DataRange(actor, false, self || other.self, ids);
    }

    public boolean allows(UUID owner, UUID organization) {
        return all || self && actor.equals(owner) || organization != null && organizationIds.contains(organization);
    }

    public void require(UUID owner, UUID organization) {
        if (!allows(owner, organization)) throw new ApiException(CommonErrorCode.FORBIDDEN);
    }

    /** SQL expression without WHERE. Supply fixed column names from code, never from a request. */
    public String predicate(String owner, String organization, Map<String, Object> parameters) {
        if (!COLUMN.matcher(owner).matches() || !COLUMN.matcher(organization).matches()) {
            throw new IllegalArgumentException("Expected a column or alias.column");
        }
        if (all) return "TRUE";
        var parts = new ArrayList<String>();
        if (self) {
            bind(parameters, "scopeActor", actor);
            parts.add(owner + " = :scopeActor");
        }
        if (!organizationIds.isEmpty()) {
            bind(parameters, "scopeOrganizations", organizationIds);
            parts.add(organization + " IN (:scopeOrganizations)");
        }
        return parts.isEmpty() ? "FALSE" : "(" + String.join(" OR ", parts) + ")";
    }

    private static void bind(Map<String, Object> parameters, String key, Object value) {
        if (parameters.containsKey(key)) throw new IllegalArgumentException("Reserved parameter: " + key);
        parameters.put(key, value);
    }
}

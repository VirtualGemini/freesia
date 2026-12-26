package com.freesia.system.file.internal.storage.service;

import com.freesia.system.audit.api.Creator;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.api.FileAuthority;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import com.freesia.system.file.internal.storage.mapper.StorageWrites;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

@Component
public final class StorageSettings {
    private static final String PREFIX = "system:file-config:";
    private final FileActions actions;
    private final FileAuthority authority;
    private final StorageQueries queries;
    private final StorageWrites writes;
    private final ObjectsOnStorage objects;
    private final StorageInput settings;
    public StorageSettings(FileActions actions, StorageQueries queries, StorageWrites writes,
                           ObjectsOnStorage objects, StorageInput settings, FileAuthority authority) {
        this.authority = authority;
        this.actions = actions; this.queries = queries; this.writes = writes; this.objects = objects; this.settings = settings;
    }

    public static final class Input {
        public UUID id;
        public String name;
        public int storage;
        public String config;
        public Boolean master;
        private boolean hasRemark;
        private String remark;

        public void setRemark(String value) {
            hasRemark = true;
            remark = value == null || value.isBlank() ? null : value.strip();
        }
        @JsonAnySetter public void rejectUnknown(String key, Object value) {
            throw new IllegalArgumentException("Unsupported storage field");
        }
        @Override public String toString() { return "StorageInput[redacted]"; }
    }
    /** Only adapter type codes, not configuration metadata, are needed in the create form. */
    public Set<Integer> supported(String token) {
        UUID actor = actions.actor(token);
        return actions.inspect(() -> {
            try { actions.shared(actor, PREFIX + "query"); }
            catch (ApiException denied) {
                if (denied.errorCode() != CommonErrorCode.FORBIDDEN) throw denied;
                actions.shared(actor, PREFIX + "create");
            }
            return objects.types();
        });
    }
    public <T> T read(String token, Supplier<T> work) {
        UUID actor = actions.actor(token);
        return actions.inspect(() -> {
            actions.shared(actor, PREFIX + "query");
            return work.get();
        });
    }
    private <T> T change(String token, String permission, UUID id, Function<UUID, T> work) {
        UUID actor = actions.actor(token);
        return actions.change(actor, permission, id, () -> {
            // A single shared write target, not a collection owned by individual creators or departments.
            actions.shared(actor, permission);
            return work.apply(actor);
        });
    }
    private Location parse(Input input, UUID id, Location old) {
        if ((old == null) != (input.id == null) || input.name == null || input.name.isBlank() || input.name.length() > 100
                || input.remark != null && input.remark.length() > 500 || Boolean.TRUE.equals(input.master)) {
            throw FileError.INVALID.error();
        }
        return settings.parse(id, objects.client(input.storage), input.config, old);
    }

    private void saveLocation(Location location, Location old, boolean newRevision, Creator creator) {
        var id = location.configId();
        String authority = location.target().authority();
        if (location.access() != null && (old == null || !location.access().equals(old.access()))
                && writes.access(id, authority, location.access(), creator) != 1) {
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
        if (newRevision && writes.revision(id, authority, location.target(), creator) != 1) {
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
    public UUID create(String token, Input input) {
        return change(token, PREFIX + "create", input.id, actor -> {
            var creator = actions.creator(actor);
            UUID id = queries.allocate();
            var location = parse(input, id, null);
            if (writes.create(id, input.name.strip(), input.storage, input.remark, creator) != 1) {
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            }
            saveLocation(location, null, true, creator);
            return id;
        });
    }

    public boolean update(String token, Input input) {
        UUID actor = actions.actor(token);
        String permission = PREFIX + "update";
        Location previous;
        Location candidate;
        boolean verified;
        try {
            previous = actions.inspect(() -> {
                actions.shared(actor, permission);
                if (input.id == null) throw FileError.INVALID.error();
                return queries.location(input.id);
            });
            candidate = parse(input, input.id, previous);
            verified = previous.equals(candidate) || queries.current().filter(previous::equals).isPresent()
                    && objects.writable(candidate);
        } catch (RuntimeException failure) {
            actions.failed(actor, permission, input.id, failure);
            throw failure;
        }
        return actions.change(actor, permission, input.id, () -> {
            actions.shared(actor, permission);
            if (!previous.equals(queries.location(input.id))) throw FileError.BUSY.error();
            if (!verified && queries.current().filter(previous::equals).isPresent()) throw FileError.SETTINGS_UNAVAILABLE.error();
            // A template has no credential authority. Bind it even if the endpoint is unchanged.
            boolean moved = !candidate.target().equals(previous.target())
                    || previous.needsCredentials() && candidate.access() != null;
            if (writes.edit(input.id, input.name.strip(), input.hasRemark, input.remark, moved) != 1) {
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            }
            saveLocation(candidate, previous, moved, actions.creator(actor));
            return true;
        });
    }

    private Location configured(UUID id) {
        var location = queries.location(id);
        if (location.needsCredentials()) throw FileError.SECRET.error();
        return location;
    }

    public boolean enabled(String token, UUID id, int enabled) {
        return change(token, PREFIX + "enable", id, actor -> {
            if (enabled != 0 && enabled != 1) throw FileError.INVALID.error();
            if (enabled == 1) configured(id);
            if (writes.enable(id, enabled == 1) != 1) throw FileError.SETTINGS_MISSING.error();
            return true;
        });
    }
    public boolean makeDefault(String token, UUID id) {
        UUID actor = actions.actor(token);
        String permission = PREFIX + "master";
        Location candidate;
        try {
            candidate = actions.inspect(() -> {
                actions.shared(actor, permission);
                return configured(id);
            });
            if (!objects.writable(candidate)) throw FileError.SETTINGS_UNAVAILABLE.error();
        } catch (RuntimeException failure) {
            actions.failed(actor, permission, id, failure);
            throw failure;
        }
        return actions.change(actor, permission, id, () -> {
            actions.shared(actor, permission);
            if (!candidate.equals(queries.location(id))) throw FileError.BUSY.error();
            writes.clearDefault();
            if (writes.setDefault(id) != 1) throw FileError.SETTINGS_UNAVAILABLE.error();
            return true;
        });
    }
    public boolean delete(String token, List<UUID> ids) {
        if (ids.isEmpty() || ids.size() > 200 || ids.stream().anyMatch(Objects::isNull)) throw FileError.INVALID.error();
        var targets = ids.stream().distinct().toList();
        UUID actor = actions.actor(token);
        return actions.changeBatch(actor, PREFIX + "delete", targets, () -> {
            actions.shared(actor, PREFIX + "delete");
            for (UUID id : targets) {
                queries.location(id);
                if (writes.delete(id) != 1) throw FileError.REFERENCED.error();
            }
            return true;
        });
    }
    public boolean test(String token, UUID id) {
        UUID actor = actions.actor(token);
        String permission = PREFIX + "test";
        StoredObject object;
        try {
            object = actions.inspect(() -> {
                actions.shared(actor, permission);
                return objects.start(configured(id), "PROBE", actions.creator(actor));
            });
            objects.probe(object);
        } catch (RuntimeException failure) {
            actions.failed(actor, permission, id, failure);
            throw failure;
        }
        return actions.change(actor, permission, id, () -> {
            authority.recheckAfterTransfer(token, actor);
            actions.shared(actor, permission);
            if (!object.location().equals(queries.location(id))) throw FileError.BUSY.error();
            return true;
        });
    }
}

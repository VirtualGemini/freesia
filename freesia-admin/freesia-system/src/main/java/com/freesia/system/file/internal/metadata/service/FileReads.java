package com.freesia.system.file.internal.metadata.service;

import com.freesia.system.file.api.FileAuthority;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.metadata.query.FileQueries;
import com.freesia.system.file.internal.storage.service.ObjectsOnStorage;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.function.Function;

@Component
public final class FileReads {
    private final FileActions actions;
    private final FileAuthority authority;
    private final FileQueries files;
    private final ObjectsOnStorage objects;

    FileReads(FileActions actions, FileAuthority authority, FileQueries files, ObjectsOnStorage objects) {
        this.actions = actions; this.authority = authority; this.files = files; this.objects = objects;
    }
    public <T> T query(String token, Function<FileAuthority.Scope, T> work) {
        var actor = actions.actor(token);
        return actions.inspect(() -> work.apply(authority.require(actor, "system:file:query")));
    }
    public FileQueries.Entry download(String token, UUID id) {
        var published = files.published(id);
        if (published.isPresent()) return published.get();
        var actor = actions.actor(token);
        return actions.inspect(() -> files.get(id, authority.require(actor, "system:file:download")));
    }
    public InputStream open(FileQueries.Entry entry) {
        if (!entry.file().state().equals("READY")) throw FileError.BUSY.error();
        try { return objects.client(entry.file().storage()).open(entry.object(), entry.file().size()); }
        catch (IOException | RuntimeException unavailable) { throw FileError.READ.error(); }
    }
}

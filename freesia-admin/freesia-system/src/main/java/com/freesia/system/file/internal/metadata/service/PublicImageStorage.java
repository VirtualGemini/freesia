package com.freesia.system.file.internal.metadata.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.file.api.PublicImages;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.metadata.mapper.PublicImageWrites;
import com.freesia.system.file.internal.metadata.query.FileQueries;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.UUID;

/** Small login assets must work before private storage is configured. Commit with their binding. */
@Component
final class PublicImageStorage implements PublicImages {
    private final PublicImageWrites writes;
    private final FileQueries queries;
    PublicImageStorage(PublicImageWrites writes, FileQueries queries) {
        this.writes = writes;
        this.queries = queries;
    }

    public byte[] read(UUID id) { return queries.publicImage(id); }

    public UUID replace(Slot slot, byte[] png, Creator creator) {
        if (png.length > 524288) throw FileError.INVALID.error();
        PngImage.verify(new ByteArrayInputStream(png), png.length);
        return writes.replace(slot.name(), png, creator);
    }

    public void clear(Slot slot) { writes.clear(slot.name()); }
}

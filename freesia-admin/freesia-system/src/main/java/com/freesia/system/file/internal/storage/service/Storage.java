package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import java.io.IOException;
import java.io.InputStream;

/** Each operation owns its connection; closing an opened stream releases its resources. */
public interface Storage {
    int type();
    String directory(String input);
    /** Non-mutating readiness check, not a write/read/delete probe. */
    boolean writable(Location location);
    void put(StoredObject object, InputStream content) throws IOException;
    InputStream open(StoredObject object, long expectedSize) throws IOException;
    void remove(StoredObject object) throws IOException;
}

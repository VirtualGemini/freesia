package com.freesia.system.file.internal.metadata.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.internal.management.dto.FileError;
import java.io.*;
import java.net.URLConnection;
import java.util.Locale;

/** Count actual bytes even for chunked requests. Never trust the extension for inline rendering. */
final class UploadBody extends InputStream {
    private final BufferedInputStream source;
    private final long limit;
    private long count;
    private boolean complete;

    UploadBody(InputStream input, long limit, long length) {
        if (length > limit) throw new ApiException(CommonErrorCode.PAYLOAD_TOO_LARGE);
        if (limit < 1) throw FileError.NO_TARGET.error();
        this.source = new BufferedInputStream(input);
        this.limit = limit;
    }
    String contentType(String name) throws IOException {
        String detected = URLConnection.guessContentTypeFromStream(source);
        if (detected != null) return detected;
        String byName = URLConnection.guessContentTypeFromName(name.toLowerCase(Locale.ROOT));
        return byName == null || byName.startsWith("image/") || byName.length() > 128 ? "application/octet-stream" : byName;
    }
    @Override public int read() throws IOException {
        int next = source.read();
        add(next < 0 ? -1 : 1);
        return next;
    }
    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
        int read = source.read(buffer, offset, length);
        add(read);
        return read;
    }
    private void add(int read) {
        if (read < 0) complete = true;
        else if ((count += read) > limit) throw new ApiException(CommonErrorCode.PAYLOAD_TOO_LARGE);
    }
    long verifiedSize(long expected) {
        if (count == 0 || !complete || expected >= 0 && expected != count) throw FileError.INVALID.error();
        return count;
    }
}

package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.StoredObject;

/** Only server-generated keys below a configured, literal directory. No shell/glob expansion. */
final class RemoteDirectory {
    private RemoteDirectory() {}
    static String validate(String path) {
        if (!path.startsWith("/") || path.length() > 500) throw FileError.INVALID.error();
        if (path.equals("/")) return path;
        for (String part : path.substring(1).split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..") || !part.equals(part.strip())
                    || part.chars().anyMatch(c -> Character.isISOControl(c) || "\\*?[]".indexOf(c) >= 0)) {
                throw FileError.INVALID.error();
            }
        }
        return path;
    }
    static String key(StoredObject object) {
        String path = validate(object.location().basePath());
        return (path.equals("/") ? "/" : path + "/") + object.id();
    }
}

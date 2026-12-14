package com.freesia.system.file.internal.management.dto;

import java.util.List;

public record Page<T>(List<T> records, long total, int page, int size, long pages) {
    public Page(List<T> records, long total, int page, int size) {
        this(records, total, page, size, (total + size - 1) / size);
    }
}

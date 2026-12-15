package com.freesia.system.audit.internal.management.dto;

import java.util.List;

public record LogOptions(List<String> stages, List<String> modules, List<String> outcomeCodes) {}

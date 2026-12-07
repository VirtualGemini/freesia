package com.freesia.system.notification.internal.template.dto;

import java.util.List;
import java.util.Map;

public record Metadata(List<String> sendTypes, List<String> templateTypes, List<String> variables, List<String> languages, Map<String, ?> previewSample) {}

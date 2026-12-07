package com.freesia.system.notification.internal.template.dto;

import java.util.List;

public record Page(List<MailTemplate> records, long total, int page, int size, long pages) {}

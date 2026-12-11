package com.freesia.system.iam.internal.profile.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** An explicit null restores device-local display; omission is not a clear command. */
public class TimeZoneUpdate {
    private String timeZone;
    private boolean supplied;

    public String getTimeZone() { return timeZone; }
    public void setTimeZone(String timeZone) {
        this.timeZone = timeZone;
        supplied = true;
    }
    public boolean supplied() { return supplied; }

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unsupported time zone preference field");
    }
}

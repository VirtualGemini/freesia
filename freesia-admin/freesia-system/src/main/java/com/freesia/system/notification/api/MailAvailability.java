package com.freesia.system.notification.api;

/** A local capability check, not a remote delivery guarantee. Never claims a trial or sends mail. */
public interface MailAvailability {
    boolean available();
}

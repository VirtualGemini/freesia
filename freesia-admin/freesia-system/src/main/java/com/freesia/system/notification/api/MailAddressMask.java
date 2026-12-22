package com.freesia.system.notification.api;

/** Shared display format for validated addresses and stored recipient masks. */
public final class MailAddressMask {
    private MailAddressMask() {}

    public static String format(String address) {
        if (address == null) return null;
        int at = address.lastIndexOf('@');
        if (at < 1 || at == address.length() - 1) return null;
        return address.charAt(0) + "*****" + address.substring(at - 1);
    }
}

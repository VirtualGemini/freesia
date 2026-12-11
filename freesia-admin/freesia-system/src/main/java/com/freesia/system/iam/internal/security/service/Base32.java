package com.freesia.system.iam.internal.security.service;

import java.io.ByteArrayOutputStream;

/** Adapted from Velox 9dd4f30a Base32Codec: RFC 4648, no external codec dependency. */
final class Base32 {
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
    private Base32() {}
    static String encode(byte[] bytes) {
        StringBuilder result = new StringBuilder((bytes.length * 8 + 4) / 5);
        int buffer = 0, bits = 0;
        for (byte value : bytes) {
            buffer = (buffer << 8) | (value & 255); bits += 8;
            while (bits >= 5) { bits -= 5; result.append(ALPHABET[(buffer >> bits) & 31]); }
        }
        if (bits > 0) result.append(ALPHABET[(buffer << (5 - bits)) & 31]);
        return result.toString();
    }
    static byte[] decode(String encoded) {
        var result = new ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char character : encoded.toCharArray()) {
            if (character == '=' || Character.isWhitespace(character)) continue;
            int value = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(Character.toUpperCase(character));
            if (value < 0) throw new IllegalArgumentException("Invalid authenticator secret");
            buffer = (buffer << 5) | value; bits += 5;
            if (bits >= 8) { bits -= 8; result.write((buffer >> bits) & 255); }
        }
        return result.toByteArray();
    }
}

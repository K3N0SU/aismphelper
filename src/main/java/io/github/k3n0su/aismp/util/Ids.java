package io.github.k3n0su.aismp.util;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public final class Ids {

    private static final char[] SHORT_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();

    private static final SecureRandom SECURE = new SecureRandom();
    private static final AtomicLong SHORT_COUNTER = new AtomicLong();

    private Ids() {
    }

    public static String shortId() {
        long n = SHORT_COUNTER.incrementAndGet();
        StringBuilder out = new StringBuilder(4);
        long v = n;
        do {
            out.insert(0, SHORT_ALPHABET[(int) (v % SHORT_ALPHABET.length)]);
            v /= SHORT_ALPHABET.length;
        } while (v > 0);
        while (out.length() < 4) {
            out.insert(0, SHORT_ALPHABET[0]);
        }
        return out.toString();
    }

    public static String confirmationToken() {
        byte[] raw = new byte[6];
        SECURE.nextBytes(raw);
        StringBuilder out = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            out.append(SHORT_ALPHABET[(b & 0xFF) % SHORT_ALPHABET.length]);
            out.append(SHORT_ALPHABET[((b >> 4) & 0x0F) % SHORT_ALPHABET.length]);
        }
        return out.toString();
    }

    public static String requestId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    public static String shard(UUID uuid) {
        String hex = uuid.toString().replace("-", "");
        return hex.substring(0, 2).toLowerCase(Locale.ROOT);
    }

    public static UUID parseUuid(String raw) {
        if (raw == null || raw.length() < 32) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

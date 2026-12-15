package io.github.k3n0su.aismp.util;

import java.util.Locale;

public final class Bytes {

    private static final long KIB = 1024L;
    private static final long MIB = KIB * 1024L;
    private static final long GIB = MIB * 1024L;
    private static final long TIB = GIB * 1024L;

    private Bytes() {
    }

    public static String format(long bytes) {
        if (bytes < 0) {
            return "n/a";
        }
        if (bytes < KIB) {
            return bytes + " B";
        }
        if (bytes < MIB) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / (double) KIB);
        }
        if (bytes < GIB) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (double) MIB);
        }
        if (bytes < TIB) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / (double) GIB);
        }
        return String.format(Locale.ROOT, "%.2f TB", bytes / (double) TIB);
    }

    public static String formatMib(long bytes) {
        if (bytes < 0) {
            return "n/a";
        }
        return (bytes / MIB) + " MB";
    }

    public static String percent(double fraction) {
        if (Double.isNaN(fraction) || fraction < 0.0) {
            return "n/a";
        }
        return String.format(Locale.ROOT, "%.1f%%", fraction * 100.0);
    }

    public static String percentOf(long part, long total) {
        if (total <= 0 || part < 0) {
            return "n/a";
        }
        return percent(part / (double) total);
    }
}

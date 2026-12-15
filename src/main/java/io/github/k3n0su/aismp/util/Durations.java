package io.github.k3n0su.aismp.util;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Durations {

    private static final Map<String, Long> UNIT_SECONDS = new LinkedHashMap<>();

    static {
        UNIT_SECONDS.put("weeks", 604_800L);
        UNIT_SECONDS.put("week", 604_800L);
        UNIT_SECONDS.put("days", 86_400L);
        UNIT_SECONDS.put("day", 86_400L);
        UNIT_SECONDS.put("hours", 3_600L);
        UNIT_SECONDS.put("hour", 3_600L);
        UNIT_SECONDS.put("hrs", 3_600L);
        UNIT_SECONDS.put("hr", 3_600L);
        UNIT_SECONDS.put("minutes", 60L);
        UNIT_SECONDS.put("minute", 60L);
        UNIT_SECONDS.put("mins", 60L);
        UNIT_SECONDS.put("min", 60L);
        UNIT_SECONDS.put("seconds", 1L);
        UNIT_SECONDS.put("second", 1L);
        UNIT_SECONDS.put("secs", 1L);
        UNIT_SECONDS.put("sec", 1L);
        UNIT_SECONDS.put("ticks", 0L);
        UNIT_SECONDS.put("tick", 0L);
        UNIT_SECONDS.put("w", 604_800L);
        UNIT_SECONDS.put("d", 86_400L);
        UNIT_SECONDS.put("h", 3_600L);
        UNIT_SECONDS.put("m", 60L);
        UNIT_SECONDS.put("s", 1L);
    }

    private static final Map<String, Long> NUMBER_WORDS = new LinkedHashMap<>();

    static {
        NUMBER_WORDS.put("a", 1L);
        NUMBER_WORDS.put("an", 1L);
        NUMBER_WORDS.put("one", 1L);
        NUMBER_WORDS.put("two", 2L);
        NUMBER_WORDS.put("three", 3L);
        NUMBER_WORDS.put("four", 4L);
        NUMBER_WORDS.put("five", 5L);
        NUMBER_WORDS.put("six", 6L);
        NUMBER_WORDS.put("seven", 7L);
        NUMBER_WORDS.put("eight", 8L);
        NUMBER_WORDS.put("nine", 9L);
        NUMBER_WORDS.put("ten", 10L);
        NUMBER_WORDS.put("eleven", 11L);
        NUMBER_WORDS.put("twelve", 12L);
        NUMBER_WORDS.put("fifteen", 15L);
        NUMBER_WORDS.put("twenty", 20L);
        NUMBER_WORDS.put("thirty", 30L);
        NUMBER_WORDS.put("forty", 40L);
        NUMBER_WORDS.put("fifty", 50L);
        NUMBER_WORDS.put("sixty", 60L);
        NUMBER_WORDS.put("ninety", 90L);
    }

    private static final Pattern SEGMENT = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*([a-z]+)");

    private static final Pattern NEGATIVE_NUMBER = Pattern.compile("[-‑‒–—]\\s*\\d");

    private static final Pattern TICK_PATTERN = Pattern.compile(
            "(\\d+)\\s*ticks?\\b");

    private Durations() {
    }

    public static Optional<Duration> parse(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String s = input.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return Optional.empty();
        }

        s = s.replaceFirst("^(in|after|for|within|over)\\s+", "");

        Optional<Duration> iso = tryIso(s);
        if (iso.isPresent()) {
            return iso;
        }

        if (NEGATIVE_NUMBER.matcher(s).find()) {
            return Optional.empty();
        }

        s = normaliseWords(s);

        long totalMillis = 0L;
        boolean matchedAnything = false;

        Matcher ticks = TICK_PATTERN.matcher(s);
        StringBuilder withoutTicks = new StringBuilder();
        int cursor = 0;
        while (ticks.find()) {
            withoutTicks.append(s, cursor, ticks.start());
            totalMillis += Long.parseLong(ticks.group(1)) * 50L;
            matchedAnything = true;
            cursor = ticks.end();
        }
        withoutTicks.append(s.substring(cursor));

        Matcher m = SEGMENT.matcher(withoutTicks.toString());
        while (m.find()) {
            String unitToken = m.group(2);
            Long unitSeconds = resolveUnit(unitToken);
            if (unitSeconds == null || unitSeconds == 0L) {
                continue;
            }
            double amount = Double.parseDouble(m.group(1));
            totalMillis += Math.round(amount * unitSeconds * 1000.0);
            matchedAnything = true;
        }

        if (!matchedAnything || totalMillis <= 0L) {
            return Optional.empty();
        }
        return Optional.of(Duration.ofMillis(totalMillis));
    }

    public static Duration parseOr(String input, Duration fallback) {
        return parse(input).orElse(fallback);
    }

    private static Optional<Duration> tryIso(String s) {
        if (s.length() < 3) {
            return Optional.empty();
        }
        char c0 = s.charAt(0);
        if (c0 != 'p' && c0 != '-') {
            return Optional.empty();
        }
        try {
            Duration d = Duration.parse(s.toUpperCase(Locale.ROOT));
            return d.isZero() || d.isNegative() ? Optional.empty() : Optional.of(d);
        } catch (java.time.format.DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static String normaliseWords(String input) {
        String s = input;
        s = s.replace("half an hour", "30 minutes");
        s = s.replace("half a minute", "30 seconds");
        s = s.replace("an hour and a half", "90 minutes");
        s = s.replace("a couple of", "2");
        s = s.replace("a couple", "2");
        s = s.replace("a few", "3");
        s = s.replaceAll("\\band\\b", " ");

        for (Map.Entry<String, Long> e : NUMBER_WORDS.entrySet()) {
            s = s.replaceAll("\\b" + e.getKey() + "\\b", String.valueOf(e.getValue()));
        }
        return s;
    }

    private static Long resolveUnit(String token) {
        Long exact = UNIT_SECONDS.get(token);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, Long> e : UNIT_SECONDS.entrySet()) {
            if (token.startsWith(e.getKey())) {
                return e.getValue();
            }
        }
        return null;
    }

    public static String format(Duration duration) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            return "0s";
        }
        long totalSeconds = duration.getSeconds();
        long days = totalSeconds / 86_400;
        long hours = (totalSeconds % 86_400) / 3_600;
        long minutes = (totalSeconds % 3_600) / 60;
        long seconds = totalSeconds % 60;

        StringBuilder out = new StringBuilder();
        int shown = 0;
        if (days > 0) {
            out.append(days).append('d');
            shown++;
        }
        if (hours > 0 && shown < 2) {
            if (shown > 0) {
                out.append(' ');
            }
            out.append(hours).append('h');
            shown++;
        }
        if (minutes > 0 && shown < 2) {
            if (shown > 0) {
                out.append(' ');
            }
            out.append(minutes).append('m');
            shown++;
        }
        if (seconds > 0 && shown < 2) {
            if (shown > 0) {
                out.append(' ');
            }
            out.append(seconds).append('s');
            shown++;
        }
        if (shown == 0) {
            return duration.toMillis() + "ms";
        }
        return out.toString();
    }

    public static long toTicks(Duration duration) {
        if (duration == null || duration.isNegative()) {
            return 0L;
        }
        return (duration.toMillis() + 49L) / 50L;
    }
}

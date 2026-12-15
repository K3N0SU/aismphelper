package io.github.k3n0su.aismp.audit;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Redactor {

    private static final Pattern IPV4 = Pattern.compile(
            "\\b(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(?::\\d{1,5})?\\b");

    private static final Pattern IPV6 = Pattern.compile(
            "\\b(?:[0-9a-fA-F]{0,4}:){2,7}[0-9a-fA-F]{0,4}\\b");

    private static final Pattern SECRET = Pattern.compile(
            "(?i)\\b(bearer\\s+|api[-_]?key\\s*[:=]\\s*|token\\s*[:=]\\s*|password\\s*[:=]\\s*|secret\\s*[:=]\\s*)"
                    + "([A-Za-z0-9._\\-+/=]{8,})");

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\u2028\\u2029\\u0085]");

    private final boolean redactIps;

    public Redactor(boolean redactIps) {
        this.redactIps = redactIps;
    }

    public String scrub(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String out = neutraliseControlCharacters(raw);
        out = maskSecrets(out);
        if (redactIps) {
            out = maskIps(out);
        }
        return out;
    }

    private static String neutraliseControlCharacters(String raw) {
        String out = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        return CONTROL.matcher(out).replaceAll("");
    }

    private String maskIps(String input) {
        Matcher m = IPV4.matcher(input);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + ".x.x.x"));
        }
        m.appendTail(out);

        String result = out.toString();
        if (result.indexOf("::") >= 0 || countColons(result) >= 4) {
            result = IPV6.matcher(result).replaceAll("[ipv6-redacted]");
        }
        return result;
    }

    private static int countColons(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == ':') {
                n++;
            }
        }
        return n;
    }

    private static String maskSecrets(String input) {
        Matcher m = SECRET.matcher(input);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + "***redacted***"));
        }
        m.appendTail(out);
        return out.toString();
    }

    public boolean redactsIps() {
        return redactIps;
    }
}

package io.github.k3n0su.aismp.config;

import io.github.k3n0su.aismp.util.Durations;
import org.bukkit.configuration.ConfigurationSection;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class ConfigReader {

    private final ConfigurationSection section;
    private final String basePath;

    public ConfigReader(ConfigurationSection section, String basePath) {
        this.section = section;
        this.basePath = basePath;
    }

    private String path(String key) {
        return basePath.isEmpty() ? key : basePath + "." + key;
    }

    public ConfigReader section(String key) {
        ConfigurationSection child = section == null ? null : section.getConfigurationSection(key);
        return new ConfigReader(child, path(key));
    }

    public boolean has(String key) {
        return section != null && section.contains(key);
    }

    public String string(String key, String fallback) {
        if (section == null) {
            return fallback;
        }
        String raw = section.getString(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return raw.trim();
    }

    public String requiredString(String key) {
        String value = string(key, null);
        if (value == null) {
            throw new ConfigException(path(key), "is required but missing or blank");
        }
        return value;
    }

    public String url(String key, String fallback) {
        String raw = string(key, fallback);
        if (raw == null || raw.isBlank()) {
            throw new ConfigException(path(key), "is required but missing or blank");
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw new ConfigException(path(key),
                    "must start with http:// or https://, got '" + raw + "'");
        }
        try {
            java.net.URI.create(trimmed).toURL();
        } catch (Exception e) {
            throw new ConfigException(path(key), "is not a valid URL: '" + raw + "'");
        }
        return trimmed;
    }

    public boolean bool(String key, boolean fallback) {
        return section == null ? fallback : section.getBoolean(key, fallback);
    }

    public int integer(String key, int fallback, int min, int max) {
        if (section == null || !section.contains(key)) {
            return fallback;
        }
        int value = section.getInt(key, fallback);
        if (value < min || value > max) {
            throw new ConfigException(path(key),
                    "must be between " + min + " and " + max + ", got " + value);
        }
        return value;
    }

    public double decimal(String key, double fallback, double min, double max) {
        if (section == null || !section.contains(key)) {
            return fallback;
        }
        double value = section.getDouble(key, fallback);
        if (Double.isNaN(value) || value < min || value > max) {
            throw new ConfigException(path(key),
                    "must be between " + min + " and " + max + ", got " + value);
        }
        return value;
    }

    public Duration duration(String key, Duration fallback) {
        if (section == null || !section.contains(key)) {
            return fallback;
        }
        Object raw = section.get(key);
        if (raw instanceof Number number) {
            long seconds = number.longValue();
            if (seconds <= 0) {
                throw new ConfigException(path(key), "must be a positive number of seconds, got " + seconds);
            }
            return Duration.ofSeconds(seconds);
        }
        String text = String.valueOf(raw);
        return Durations.parse(text).orElseThrow(() -> new ConfigException(path(key),
                "is not a valid duration: '" + text + "'. Try 30, '30s', '5m' or 'ten minutes'"));
    }

    public List<String> stringList(String key) {
        if (section == null) {
            return List.of();
        }
        return section.getStringList(key).stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .toList();
    }

    public Set<String> lowerCaseSet(String key) {
        Set<String> out = new LinkedHashSet<>();
        for (String entry : stringList(key)) {
            out.add(entry.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    public Set<String> stringSet(String key) {
        return new LinkedHashSet<>(stringList(key));
    }

    public List<String> regexList(String key) {
        List<String> patterns = stringList(key);
        for (String pattern : patterns) {
            try {
                java.util.regex.Pattern.compile(pattern);
            } catch (java.util.regex.PatternSyntaxException e) {
                throw new ConfigException(path(key),
                        "contains an invalid regular expression '" + pattern + "': " + e.getDescription());
            }
        }
        return patterns;
    }

    public String textBlock(String key, String fallback) {
        if (section == null || !section.contains(key)) {
            return fallback;
        }
        if (section.isList(key)) {
            return String.join("\n", stringList(key));
        }
        String raw = section.getString(key);
        return raw == null || raw.isBlank() ? fallback : raw.strip();
    }
}

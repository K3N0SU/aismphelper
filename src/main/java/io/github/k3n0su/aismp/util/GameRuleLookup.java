package io.github.k3n0su.aismp.util;

import java.util.Locale;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;

public final class GameRuleLookup {

    private GameRuleLookup() {
    }

    public static GameRule<?> resolve(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String trimmed = name.trim();
        NamespacedKey key = NamespacedKey.fromString(trimmed.toLowerCase(Locale.ROOT));
        if (key != null) {
            GameRule<?> direct = Registry.GAME_RULE.get(key);
            if (direct != null) {
                return direct;
            }
        }
        String wanted = normalize(trimmed);
        for (GameRule<?> rule : Registry.GAME_RULE) {
            if (normalize(rule.getKey().getKey()).equals(wanted)) {
                return rule;
            }
        }
        return null;
    }

    public static String name(GameRule<?> rule) {
        return rule.getKey().getKey();
    }

    static String normalize(String name) {
        int colon = name.indexOf(':');
        String bare = colon >= 0 ? name.substring(colon + 1) : name;
        return bare.replace("_", "").toLowerCase(Locale.ROOT);
    }
}

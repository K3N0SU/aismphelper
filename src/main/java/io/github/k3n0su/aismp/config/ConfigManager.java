package io.github.k3n0su.aismp.config;

import io.github.k3n0su.aismp.Lifecycle;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ConfigManager implements Lifecycle {

    private final JavaPlugin plugin;
    private final Logger logger;

    private volatile AiConfig config;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    @Override
    public String name() {
        return "ConfigManager";
    }

    @Override
    public void start() {
        if (this.config != null) {
            return;
        }
        this.config = loadOrThrow();
        logger.info("Configuration loaded: backend=" + config.backend().type()
                + " model=" + config.backend().model()
                + " rules=" + config.directives().rules().size()
                + " hard-constraints=" + describeConstraintCount());
    }

    public AiConfig config() {
        AiConfig snapshot = config;
        if (snapshot == null) {
            throw new IllegalStateException("ConfigManager has not started");
        }
        return snapshot;
    }

    public ReloadResult reload() {
        try {
            AiConfig fresh = loadOrThrow();
            AiConfig previous = this.config;
            this.config = fresh;
            List<String> changes = describeChanges(previous, fresh);
            logger.info("Configuration reloaded"
                    + (changes.isEmpty() ? " (no effective changes)" : ": " + String.join(", ", changes)));
            return ReloadResult.success(changes);
        } catch (ConfigException e) {
            logger.warning("Configuration reload rejected, keeping the previous settings: " + e.getMessage());
            return ReloadResult.invalid(e.path(), e.getMessage());
        } catch (Exception e) {
            logger.log(Level.WARNING, "Configuration reload failed, keeping the previous settings", e);
            return ReloadResult.invalid(null, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private AiConfig loadOrThrow() {
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (!file.exists()) {
            plugin.saveResource("config.yml", false);
            logger.info("Wrote a default config.yml. Set 'ai.model' to a model your backend has pulled.");
        }

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (InvalidConfigurationException e) {
            throw new ConfigException("config.yml",
                    "is not valid YAML. " + firstLineOf(e.getMessage())
                            + " Check indentation — YAML requires spaces, never tabs.");
        } catch (IOException e) {
            throw new ConfigException("config.yml", "could not be read: " + e.getMessage());
        }

        warnAboutUnknownSections(yaml);
        return ConfigLoader.load(yaml);
    }

    private void warnAboutUnknownSections(YamlConfiguration yaml) {
        List<String> known = ConfigLoader.knownSections();
        for (String key : yaml.getKeys(false)) {
            if (!known.contains(key)) {
                logger.warning("config.yml has an unrecognised top-level section '" + key
                        + "' which will be ignored. Known sections: " + String.join(", ", known));
            }
        }
    }

    private static String firstLineOf(String message) {
        if (message == null) {
            return "";
        }
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    private String describeConstraintCount() {
        AiConfig.HardConstraints h = config.directives().hardConstraints();
        int total = h.forbiddenTools().size() + h.forbiddenCommands().size()
                + h.protectedPlayers().size() + h.protectedWorlds().size()
                + h.alwaysConfirm().size() + (h.hasPlayerCap() ? 1 : 0);
        return String.valueOf(total);
    }

    private static List<String> describeChanges(AiConfig before, AiConfig after) {
        List<String> changes = new ArrayList<>();
        if (before == null) {
            return changes;
        }
        if (!before.backend().equals(after.backend())) {
            changes.add("AI backend");
        }
        if (!before.directives().equals(after.directives())) {
            changes.add("operator directives");
        }
        if (!before.security().equals(after.security())) {
            changes.add("security");
        }
        if (!before.behavior().equals(after.behavior())) {
            changes.add("behaviour analysis");
        }
        if (!before.alerts().equals(after.alerts())) {
            changes.add("alerts");
        }
        if (!before.context().equals(after.context())) {
            changes.add("context");
        }
        if (!before.memory().equals(after.memory())) {
            changes.add("memory");
        }
        if (!before.reasoning().equals(after.reasoning())) {
            changes.add("reasoning");
        }
        if (!before.metrics().equals(after.metrics())) {
            changes.add("metrics");
        }
        if (!before.logging().equals(after.logging())) {
            changes.add("logging");
        }
        if (!before.integrations().equals(after.integrations())) {
            changes.add("integrations");
        }
        return changes;
    }

    public record ReloadResult(boolean ok, List<String> changed, String path, String error) {

        public ReloadResult {
            changed = List.copyOf(changed);
        }

        static ReloadResult success(List<String> changed) {
            return new ReloadResult(true, changed, null, null);
        }

        static ReloadResult invalid(String path, String error) {
            return new ReloadResult(false, List.of(), path, error);
        }
    }
}

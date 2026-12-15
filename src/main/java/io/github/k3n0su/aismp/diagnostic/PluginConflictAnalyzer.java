package io.github.k3n0su.aismp.diagnostic;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class PluginConflictAnalyzer {

    private static final Map<String, List<String>> COMPETING = new LinkedHashMap<>();

    static {
        COMPETING.put("permissions", List.of("LuckPerms", "PermissionsEx", "UltraPermissions",
                "GroupManager", "zPermissions"));
        COMPETING.put("world management", List.of("Multiverse-Core", "MyWorlds", "PhantomWorlds",
                "Hyperverse"));
        COMPETING.put("chat formatting", List.of("EssentialsXChat", "LPC", "ChatControl",
                "DeluxeChat", "VentureChat"));
        COMPETING.put("anti-cheat", List.of("Matrix", "Vulcan", "Themis", "Grim", "GrimAC",
                "Spartan", "NoCheatPlus", "AntiCheatReloaded"));
        COMPETING.put("economy", List.of("EssentialsX", "CMI", "iConomy", "TheNewEconomy"));
        COMPETING.put("region protection", List.of("WorldGuard", "GriefPrevention",
                "GriefDefender", "RedProtect", "Lands"));
    }

    private PluginConflictAnalyzer() {
    }

    public record Finding(String subject, String description, Severity severity) {

        public enum Severity {
            PROBLEM,
            WORTH_CHECKING
        }
    }

    public static List<Finding> analyse() {
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        List<Finding> findings = new ArrayList<>();

        findings.addAll(failedToEnable(plugins));
        findings.addAll(missingSoftDependencies(plugins));
        findings.addAll(competingPlugins(plugins));

        return findings;
    }

    private static List<Finding> failedToEnable(Plugin[] plugins) {
        List<Finding> findings = new ArrayList<>();
        for (Plugin plugin : plugins) {
            if (!plugin.isEnabled()) {
                findings.add(new Finding(plugin.getName(),
                        "is installed but not enabled. It either failed to load or was disabled "
                                + "deliberately. If it failed, the reason is in the log from startup, and "
                                + "anything depending on it will not work.",
                        Finding.Severity.PROBLEM));
            }
        }
        return findings;
    }

    private static List<Finding> missingSoftDependencies(Plugin[] plugins) {
        List<Finding> findings = new ArrayList<>();
        Set<String> present = new java.util.HashSet<>();
        for (Plugin plugin : plugins) {
            present.add(plugin.getName().toLowerCase(Locale.ROOT));
        }

        for (Plugin plugin : plugins) {
            for (String dependency : plugin.getPluginMeta().getPluginDependencies()) {
                if (!present.contains(dependency.toLowerCase(Locale.ROOT))) {
                    findings.add(new Finding(plugin.getName(),
                            "requires " + dependency + ", which is not installed. This plugin should "
                                    + "not have loaded at all, so it is very likely broken.",
                            Finding.Severity.PROBLEM));
                }
            }
        }
        return findings;
    }

    private static List<Finding> competingPlugins(Plugin[] plugins) {
        Map<String, List<String>> byResponsibility = new TreeMap<>();

        for (Plugin plugin : plugins) {
            if (!plugin.isEnabled()) {
                continue;
            }
            String name = plugin.getName();
            COMPETING.forEach((responsibility, candidates) -> {
                for (String candidate : candidates) {
                    if (candidate.equalsIgnoreCase(name)) {
                        byResponsibility.computeIfAbsent(responsibility,
                                key -> new ArrayList<>()).add(name);
                    }
                }
            });
        }

        List<Finding> findings = new ArrayList<>();
        byResponsibility.forEach((responsibility, names) -> {
            if (names.size() > 1) {
                findings.add(new Finding(String.join(" and ", names),
                        "both handle " + responsibility + ". This is often intentional, but when two "
                                + "plugins each try to be authoritative the result depends on load order, "
                                + "which makes problems hard to reproduce. Worth confirming you meant to "
                                + "run both.",
                        Finding.Severity.WORTH_CHECKING));
            }
        });
        return findings;
    }

    public static String summarise() {
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        int enabled = 0;
        for (Plugin plugin : plugins) {
            if (plugin.isEnabled()) {
                enabled++;
            }
        }
        int disabled = plugins.length - enabled;
        return plugins.length + " plugin(s), " + enabled + " enabled"
                + (disabled > 0 ? ", " + disabled + " NOT enabled" : "");
    }
}

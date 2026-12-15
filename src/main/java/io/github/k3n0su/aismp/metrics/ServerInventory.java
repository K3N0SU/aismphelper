package io.github.k3n0su.aismp.metrics;

import io.github.k3n0su.aismp.util.GameRuleLookup;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ServerInventory(
        String minecraftVersion,
        String serverBrand,
        String serverVersion,
        String javaVersion,
        String javaVendor,
        String osName,
        String osArch,
        int viewDistance,
        int simulationDistance,
        boolean onlineMode,
        boolean whitelistEnabled,
        List<WorldInfo> worlds,
        List<PluginInfo> plugins,
        List<DatapackInfo> datapacks,
        ResourcePackInfo resourcePack,
        int scoreboardObjectives,
        int scoreboardTeams,
        int apiRegisteredBossBars,
        long collectedAtEpochMs
) {

    public ServerInventory {
        worlds = List.copyOf(worlds);
        plugins = List.copyOf(plugins);
        datapacks = List.copyOf(datapacks);
    }

    public record WorldInfo(
            String name,
            String environment,
            int chunks,
            int entities,
            int tileEntities,
            int players,
            long seed,
            String difficulty,
            long time,
            boolean storm,
            boolean thundering,
            boolean pvp,
            Map<String, String> nonDefaultRules
    ) {
        public WorldInfo {
            nonDefaultRules = Map.copyOf(nonDefaultRules);
        }
    }

    public record PluginInfo(
            String name,
            String version,
            boolean enabled,
            List<String> authors,
            String apiVersion,
            List<String> depends,
            List<String> softDepends,
            List<String> commands
    ) {
        public PluginInfo {
            authors = List.copyOf(authors);
            depends = List.copyOf(depends);
            softDepends = List.copyOf(softDepends);
            commands = List.copyOf(commands);
        }
    }

    public record DatapackInfo(
            String name,
            String title,
            boolean enabled,
            boolean required,
            String compatibility,
            String source
    ) {
    }

    public record ResourcePackInfo(boolean configured, String url, boolean required) {
        static ResourcePackInfo none() {
            return new ResourcePackInfo(false, "", false);
        }
    }

    public static ServerInventory collect(long nowEpochMs) {
        return new ServerInventory(
                safe(Bukkit::getMinecraftVersion, "unknown"),
                safe(Bukkit::getName, "unknown"),
                safe(Bukkit::getVersion, "unknown"),
                System.getProperty("java.version", "unknown"),
                System.getProperty("java.vendor", "unknown"),
                System.getProperty("os.name", "unknown"),
                System.getProperty("os.arch", "unknown"),
                safe(Bukkit::getViewDistance, -1),
                safe(Bukkit::getSimulationDistance, -1),
                safe(Bukkit::getOnlineMode, true),
                safe(Bukkit::hasWhitelist, false),
                collectWorlds(),
                collectPlugins(),
                collectDatapacks(),
                collectResourcePack(),
                safe(() -> Bukkit.getScoreboardManager().getMainScoreboard().getObjectives().size(), -1),
                safe(() -> Bukkit.getScoreboardManager().getMainScoreboard().getTeams().size(), -1),
                countBossBars(),
                nowEpochMs);
    }

    private static List<WorldInfo> collectWorlds() {
        List<WorldInfo> out = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            try {
                out.add(new WorldInfo(
                        world.getName(),
                        world.getEnvironment().name(),
                        world.getChunkCount(),
                        world.getEntityCount(),
                        world.getTileEntityCount(),
                        world.getPlayers().size(),
                        world.getSeed(),
                        world.getDifficulty().name(),
                        world.getTime(),
                        world.hasStorm(),
                        world.isThundering(),
                        Boolean.TRUE.equals(world.getGameRuleValue(GameRules.PVP)),
                        nonDefaultGameRules(world)));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static Map<String, String> nonDefaultGameRules(World world) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String ruleName : world.getGameRules()) {
            try {
                GameRule<?> rule = GameRuleLookup.resolve(ruleName);
                if (rule == null) {
                    continue;
                }
                Object value = world.getGameRuleValue(rule);
                Object defaultValue = world.getGameRuleDefault(rule);
                if (value != null && !value.equals(defaultValue)) {
                    out.put(ruleName, String.valueOf(value));
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static List<PluginInfo> collectPlugins() {
        List<PluginInfo> out = new ArrayList<>();
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            try {
                @SuppressWarnings("deprecation")
                var desc = plugin.getDescription();
                String apiVersion = desc.getAPIVersion();
                out.add(new PluginInfo(
                        plugin.getName(),
                        desc.getVersion(),
                        plugin.isEnabled(),
                        desc.getAuthors(),
                        apiVersion == null ? "legacy" : apiVersion,
                        desc.getDepend(),
                        desc.getSoftDepend(),
                        List.copyOf(desc.getCommands().keySet())));
            } catch (Throwable ignored) {
                out.add(new PluginInfo(plugin.getName(), "unknown", plugin.isEnabled(),
                        List.of(), "unknown", List.of(), List.of(), List.of()));
            }
        }
        out.sort(Comparator.comparing(PluginInfo::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private static List<DatapackInfo> collectDatapacks() {
        List<DatapackInfo> out = new ArrayList<>();
        try {
            for (var pack : Bukkit.getDatapackManager().getPacks()) {
                try {
                    out.add(new DatapackInfo(
                            pack.getName(),
                            Text.toPlain(pack.getTitle()),
                            pack.isEnabled(),
                            pack.isRequired(),
                            pack.getCompatibility().name(),
                            String.valueOf(pack.getSource())));
                } catch (Throwable ignored) {
                    out.add(new DatapackInfo(pack.getName(), pack.getName(),
                            false, false, "UNKNOWN", "unknown"));
                }
            }
        } catch (Throwable ignored) {
        }
        out.sort(Comparator.comparing(DatapackInfo::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private static ResourcePackInfo collectResourcePack() {
        try {
            var pack = Bukkit.getServer().getServerResourcePack();
            if (pack == null) {
                return ResourcePackInfo.none();
            }
            return new ResourcePackInfo(true, pack.getUrl(), pack.isRequired());
        } catch (Throwable ignored) {
            return ResourcePackInfo.none();
        }
    }

    private static int countBossBars() {
        try {
            int count = 0;
            var it = Bukkit.getBossBars();
            while (it.hasNext()) {
                it.next();
                count++;
            }
            return count;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static <T> T safe(java.util.function.Supplier<T> supplier, T fallback) {
        try {
            T value = supplier.get();
            return value == null ? fallback : value;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public long enabledPluginCount() {
        return plugins.stream().filter(PluginInfo::enabled).count();
    }

    public List<DatapackInfo> incompatibleDatapacks() {
        return datapacks.stream()
                .filter(d -> !"COMPATIBLE".equals(d.compatibility()))
                .toList();
    }
}

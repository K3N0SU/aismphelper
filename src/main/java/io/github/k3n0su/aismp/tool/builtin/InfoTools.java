package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolContext;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.GameRuleLookup;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.GameRules;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class InfoTools {

    private InfoTools() {
    }

    public static List<Tool> all() {
        return List.of(
                serverPerformance(),
                serverInfo(),
                playerList(),
                playerInfo(),
                playerInventory(),
                worldList(),
                worldInfo(),
                entityCount(),
                pluginList(),
                pluginInfo(),
                gameruleList());
    }

    public static Tool serverPerformance() {
        return new ReadOnlyTool(
                "server_performance",
                "Current TPS, tick time percentiles, memory and CPU. Use this first for any question "
                        + "about lag, performance, or whether the server is healthy.",
                List.of("lag", "lagging", "tps", "slow", "performance", "mspt", "memory", "ram",
                        "cpu", "heap", "stutter", "freeze", "health"),
                null,
                context -> {
                    var metrics = context.metrics().current();
                    StringBuilder detail = new StringBuilder(metrics.toContextLine());

                    detail.append("\nAssessment: ");
                    if (metrics.tpsHealth() == io.github.k3n0su.aismp.metrics.ServerMetrics.Health.NOT_APPLICABLE) {
                        detail.append("TPS is not a meaningful signal right now because the tick loop is "
                                + "frozen or sprinting by operator instruction.");
                    } else if (metrics.tpsHealth() == io.github.k3n0su.aismp.metrics.ServerMetrics.Health.GOOD) {
                        detail.append("performance is healthy. If a player reports lag, it is more likely "
                                + "their connection than the server.");
                    } else {
                        detail.append("performance is degraded. ");
                        if (metrics.isHeapPressured()) {
                            detail.append("Heap is above 90%, so garbage-collection pauses are the most "
                                    + "likely cause. ");
                        }
                        if (metrics.msptP95() > metrics.msptMean() * 3) {
                            detail.append("The p95 tick time is far above the mean, which points to "
                                    + "periodic stalls rather than sustained overload - look for a "
                                    + "scheduled task, chunk generation, or a large redstone contraption. ");
                        } else {
                            detail.append("Tick times are consistently high, which points to sustained "
                                    + "load such as entity count or plugin overhead. ");
                        }
                    }
                    return ActionResult.report("Reported server performance.", detail.toString());
                });
    }

    public static Tool serverInfo() {
        return new ReadOnlyTool(
                "server_info",
                "Server version, Java version, uptime, player count, view distance, whitelist and "
                        + "online-mode state.",
                List.of("version", "uptime", "java", "paper", "whitelist", "online", "motd", "port"),
                null,
                context -> {
                    var inventory = io.github.k3n0su.aismp.metrics.ServerInventory.collect(
                            System.currentTimeMillis());
                    var metrics = context.metrics().current();

                    StringBuilder detail = new StringBuilder();
                    detail.append("Minecraft ").append(inventory.minecraftVersion())
                            .append(" on ").append(inventory.serverBrand())
                            .append(" (").append(inventory.serverVersion()).append(")\n");
                    detail.append("Java ").append(inventory.javaVersion())
                            .append(" (").append(inventory.javaVendor()).append(") on ")
                            .append(inventory.osName()).append(' ').append(inventory.osArch()).append('\n');
                    detail.append("Uptime ").append(Durations.format(
                            Duration.ofMillis(metrics.uptimeMillis()))).append('\n');
                    detail.append("Players ").append(metrics.onlinePlayers())
                            .append('/').append(metrics.maxPlayers()).append('\n');
                    detail.append("View distance ").append(inventory.viewDistance())
                            .append(", simulation distance ").append(inventory.simulationDistance())
                            .append('\n');
                    detail.append("Online mode ").append(inventory.onlineMode())
                            .append(", whitelist ").append(inventory.whitelistEnabled()).append('\n');
                    detail.append("Worlds ").append(inventory.worlds().size())
                            .append(", plugins ").append(inventory.enabledPluginCount())
                            .append(" enabled of ").append(inventory.plugins().size())
                            .append(", datapacks ").append(inventory.datapacks().size());

                    if (!inventory.incompatibleDatapacks().isEmpty()) {
                        detail.append("\nWARNING: version-mismatched datapack(s): ");
                        detail.append(String.join(", ", inventory.incompatibleDatapacks().stream()
                                .map(pack -> pack.name() + " (" + pack.compatibility() + ")").toList()));
                    }
                    return ActionResult.report("Reported server information.", detail.toString());
                });
    }

    public static Tool playerList() {
        return new ReadOnlyTool(
                "player_list",
                "List online players with their world, ping, game mode and health. Use this to find out "
                        + "who is on the server.",
                List.of("online", "who", "list", "connected", "ping", "gamemode"),
                null,
                context -> {
                    var players = new ArrayList<>(Bukkit.getOnlinePlayers());
                    if (players.isEmpty()) {
                        return ActionResult.report("No players are online.", "The server is empty.");
                    }
                    players.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));

                    int limit = context.config().context().maxPlayersListed();
                    StringBuilder detail = new StringBuilder();
                    detail.append(players.size()).append(" player(s) online:\n");

                    int shown = 0;
                    for (Player player : players) {
                        if (shown >= limit) {
                            detail.append("...and ").append(players.size() - shown).append(" more.");
                            break;
                        }
                        detail.append("- ").append(player.getName())
                                .append(" in ").append(player.getWorld().getName())
                                .append(String.format(Locale.ROOT, " at (%.0f, %.0f, %.0f)",
                                        player.getX(), player.getY(), player.getZ()))
                                .append(", ").append(player.getGameMode().name().toLowerCase(Locale.ROOT))
                                .append(", ").append(player.getPing()).append("ms ping")
                                .append(String.format(Locale.ROOT, ", %.0f/%.0f health",
                                        player.getHealth(), maxHealth(player)));
                        if (player.isOp()) {
                            detail.append(", OPERATOR");
                        }
                        detail.append('\n');
                        shown++;
                    }
                    return ActionResult.report(players.size() + " player(s) online.", detail.toString());
                });
    }

    public static Tool playerInfo() {
        return new ReadOnlyTool(
                "player_info",
                "Detailed information about one online player: location, health, food, experience, "
                        + "game mode, ping, client brand and permissions of note.",
                List.of("player", "info", "details", "inspect", "about", "ping", "location", "coords"),
                JsonSchema.object("player_info")
                        .stringProperty("player", "The exact name of the online player.", true)
                        .build(),
                context -> {
                    Player player = context.resolvePlayer(context.params().requireString("player"));
                    StringBuilder detail = new StringBuilder();

                    detail.append("Player: ").append(player.getName())
                            .append(" (").append(player.getUniqueId()).append(")\n");
                    detail.append("World: ").append(player.getWorld().getName())
                            .append(String.format(Locale.ROOT, " at (%.1f, %.1f, %.1f)",
                                    player.getX(), player.getY(), player.getZ()))
                            .append(String.format(Locale.ROOT, ", facing yaw %.0f pitch %.0f",
                                    player.getYaw(), player.getPitch())).append('\n');
                    detail.append("Game mode: ").append(player.getGameMode().name()).append('\n');
                    detail.append(String.format(Locale.ROOT, "Health: %.1f/%.1f, food %d, saturation %.1f%n",
                            player.getHealth(), maxHealth(player),
                            player.getFoodLevel(), player.getSaturation()));
                    detail.append("Experience: level ").append(player.getLevel())
                            .append(", total ").append(player.getTotalExperience()).append('\n');
                    detail.append("Ping: ").append(player.getPing()).append("ms\n");
                    detail.append("Client: ").append(
                            player.getClientBrandName() == null
                                    ? "unknown" : player.getClientBrandName()).append('\n');
                    detail.append("Flying: ").append(player.isFlying())
                            .append(", sneaking ").append(player.isSneaking())
                            .append(", sprinting ").append(player.isSprinting())
                            .append(", on ground ").append(((Entity) player).isOnGround()).append('\n');
                    detail.append("Operator: ").append(player.isOp()).append('\n');
                    detail.append("First played: ").append(
                            player.hasPlayedBefore()
                                    ? Durations.format(Duration.ofMillis(
                                    System.currentTimeMillis() - player.getFirstPlayed())) + " ago"
                                    : "this is their first session");

                    if (!player.getActivePotionEffects().isEmpty()) {
                        detail.append("\nActive effects: ");
                        detail.append(String.join(", ", player.getActivePotionEffects().stream()
                                .map(effect -> effect.getType().getKey().getKey()
                                        + " " + (effect.getAmplifier() + 1))
                                .toList()));
                    }
                    return ActionResult.report("Reported details for " + player.getName(),
                            detail.toString());
                });
    }

    public static Tool playerInventory() {
        return new ReadOnlyTool(
                "player_inventory",
                "List the contents of an online player's inventory, including armour and off-hand. "
                        + "Use when investigating what a player is carrying or how they obtained an item.",
                List.of("inventory", "items", "carrying", "holding", "armour", "armor", "gear",
                        "suspicious", "illegal", "enchant"),
                JsonSchema.object("player_inventory")
                        .stringProperty("player", "The exact name of the online player.", true)
                        .build(),
                context -> {
                    Player player = context.resolvePlayer(context.params().requireString("player"));
                    var inventory = player.getInventory();
                    StringBuilder detail = new StringBuilder();
                    detail.append("Inventory of ").append(player.getName()).append(":\n");

                    int itemCount = 0;
                    for (int slot = 0; slot < inventory.getSize(); slot++) {
                        ItemStack stack = inventory.getItem(slot);
                        if (stack == null || stack.getType().isAir()) {
                            continue;
                        }
                        itemCount++;
                        detail.append("- slot ").append(slot).append(": ")
                                .append(describeItem(stack)).append('\n');
                    }
                    if (itemCount == 0) {
                        detail.append("(empty)\n");
                    }

                    ItemStack offHand = inventory.getItemInOffHand();
                    if (offHand != null && !offHand.getType().isAir()) {
                        detail.append("- off-hand: ").append(describeItem(offHand)).append('\n');
                    }
                    for (ItemStack armour : inventory.getArmorContents()) {
                        if (armour != null && !armour.getType().isAir()) {
                            detail.append("- armour: ").append(describeItem(armour)).append('\n');
                        }
                    }
                    return ActionResult.report(
                            "Listed " + itemCount + " item stack(s) held by " + player.getName(),
                            detail.toString());
                });
    }

    private static String describeItem(ItemStack stack) {
        StringBuilder sb = new StringBuilder();
        sb.append(stack.getAmount()).append("x ")
                .append(stack.getType().name().toLowerCase(Locale.ROOT));

        var meta = stack.getItemMeta();
        if (meta != null) {
            if (meta.hasDisplayName()) {
                sb.append(" named \"").append(Text.toPlain(meta.displayName())).append('"');
            }
            if (meta.hasEnchants()) {
                List<String> enchantments = new ArrayList<>();
                meta.getEnchants().forEach((enchantment, level) -> {
                    String name = enchantment.getKey().getKey();
                    if (level > enchantment.getMaxLevel()) {
                        enchantments.add(name + " " + level
                                + " (ABOVE the vanilla maximum of " + enchantment.getMaxLevel() + ")");
                    } else {
                        enchantments.add(name + " " + level);
                    }
                });
                sb.append(" enchanted with ").append(String.join(", ", enchantments));
            }
        }
        return sb.toString();
    }

    public static Tool worldList() {
        return new ReadOnlyTool(
                "world_list",
                "List all worlds with their environment, chunk count, entity count and player count. "
                        + "Use this before acting on a world, to get its exact name.",
                List.of("world", "worlds", "dimension", "nether", "end", "chunks"),
                null,
                context -> {
                    List<World> worlds = Bukkit.getWorlds();
                    World primary = worlds.isEmpty() ? null : worlds.get(0);

                    StringBuilder detail = new StringBuilder();
                    for (World world : worlds) {
                        detail.append("- ").append(world.getName())
                                .append(" (").append(world.getEnvironment().name()
                                        .toLowerCase(Locale.ROOT)).append(")")
                                .append(": ").append(world.getChunkCount()).append(" chunks, ")
                                .append(world.getEntityCount()).append(" entities, ")
                                .append(world.getTileEntityCount()).append(" block-entities, ")
                                .append(world.getPlayers().size()).append(" players, time ")
                                .append(world.getTime())
                                .append(world.hasStorm() ? ", raining" : "")
                                .append(world.isThundering() ? ", thundering" : "")
                                .append(world.equals(primary) ? " [PRIMARY, cannot be deleted]" : "")
                                .append('\n');
                    }
                    return ActionResult.report(worlds.size() + " world(s).", detail.toString());
                });
    }

    public static Tool worldInfo() {
        return new ReadOnlyTool(
                "world_info",
                "Detailed information about one world: time, weather, difficulty, seed, spawn point, "
                        + "and any gamerules that differ from their defaults.",
                List.of("world", "time", "weather", "difficulty", "seed", "spawn", "gamerule"),
                JsonSchema.object("world_info")
                        .stringProperty("world", "The world name. Defaults to your current world.", false)
                        .build(),
                context -> {
                    World world = context.resolveWorldOrDefault("world");
                    StringBuilder detail = new StringBuilder();

                    long time = world.getTime();
                    detail.append("World: ").append(world.getName())
                            .append(" (").append(world.getEnvironment().name()).append(")\n");
                    detail.append("Time: ").append(time).append(" ticks (")
                            .append(describeTimeOfDay(time)).append(")\n");
                    detail.append("Weather: ").append(world.hasStorm() ? "raining" : "clear")
                            .append(world.isThundering() ? " and thundering" : "").append('\n');
                    detail.append("Difficulty: ").append(world.getDifficulty().name()).append('\n');
                    detail.append("PvP: ").append(Boolean.TRUE.equals(world.getGameRuleValue(GameRules.PVP))).append('\n');
                    detail.append("Seed: ").append(world.getSeed()).append('\n');
                    var spawn = world.getSpawnLocation();
                    detail.append(String.format(Locale.ROOT, "Spawn: (%.0f, %.0f, %.0f)%n",
                            spawn.getX(), spawn.getY(), spawn.getZ()));
                    detail.append("Chunks ").append(world.getChunkCount())
                            .append(", entities ").append(world.getEntityCount())
                            .append(", block-entities ").append(world.getTileEntityCount()).append('\n');

                    Map<String, String> nonDefault = new LinkedHashMap<>();
                    for (String ruleName : world.getGameRules()) {
                        GameRule<?> rule = GameRuleLookup.resolve(ruleName);
                        if (rule == null) {
                            continue;
                        }
                        Object value = world.getGameRuleValue(rule);
                        Object defaultValue = world.getGameRuleDefault(rule);
                        if (value != null && !value.equals(defaultValue)) {
                            nonDefault.put(ruleName, String.valueOf(value));
                        }
                    }
                    if (nonDefault.isEmpty()) {
                        detail.append("All gamerules are at their defaults.");
                    } else {
                        detail.append("Non-default gamerules: ");
                        detail.append(String.join(", ", nonDefault.entrySet().stream()
                                .map(entry -> entry.getKey() + "=" + entry.getValue()).toList()));
                    }
                    return ActionResult.report("Reported details for world " + world.getName(),
                            detail.toString());
                });
    }

    public static String describeTimeOfDay(long ticks) {
        long time = ((ticks % 24000) + 24000) % 24000;
        if (time < 1000) {
            return "sunrise";
        }
        if (time < 6000) {
            return "morning";
        }
        if (time < 11000) {
            return "midday";
        }
        if (time < 13000) {
            return "sunset";
        }
        if (time < 18000) {
            return "night";
        }
        if (time < 23000) {
            return "midnight";
        }
        return "pre-dawn";
    }

    public static Tool entityCount() {
        return new ReadOnlyTool(
                "entity_count",
                "Count entities by type in a world, highest first. Use this to find entity-related lag "
                        + "such as mob farms or dropped-item accumulation.",
                List.of("entity", "entities", "mobs", "count", "lag", "farm", "items", "dropped"),
                JsonSchema.object("entity_count")
                        .stringProperty("world", "The world name. Defaults to your current world.", false)
                        .integerProperty("limit", "How many entity types to list.", 1, 100, false)
                        .build(),
                context -> {
                    World world = context.resolveWorldOrDefault("world");
                    int limit = context.params().intInRange("limit", 15, 1, 100);

                    Map<EntityType, Integer> counts = new LinkedHashMap<>();
                    for (Entity entity : world.getEntities()) {
                        counts.merge(entity.getType(), 1, Integer::sum);
                    }
                    if (counts.isEmpty()) {
                        return ActionResult.report("No entities in " + world.getName(),
                                "The world has no loaded entities.");
                    }

                    List<Map.Entry<EntityType, Integer>> sorted = new ArrayList<>(counts.entrySet());
                    sorted.sort(Map.Entry.<EntityType, Integer>comparingByValue().reversed());

                    StringBuilder detail = new StringBuilder();
                    detail.append("Entities in ").append(world.getName())
                            .append(" (").append(world.getEntityCount()).append(" total):\n");
                    int shown = 0;
                    for (var entry : sorted) {
                        if (shown++ >= limit) {
                            break;
                        }
                        detail.append("- ").append(entry.getKey().name().toLowerCase(Locale.ROOT))
                                .append(": ").append(entry.getValue()).append('\n');
                    }
                    if (sorted.size() > limit) {
                        detail.append("...and ").append(sorted.size() - limit).append(" more types.\n");
                    }

                    var top = sorted.get(0);
                    if (top.getValue() > 200) {
                        detail.append("NOTE: ").append(top.getValue()).append(" ")
                                .append(top.getKey().name().toLowerCase(Locale.ROOT))
                                .append(" is a high count and a plausible cause of tick-time pressure.");
                    }
                    return ActionResult.report("Counted entities in " + world.getName(),
                            detail.toString());
                });
    }

    public static Tool pluginList() {
        return new ReadOnlyTool(
                "plugin_list",
                "List installed plugins with their version and enabled state.",
                List.of("plugin", "plugins", "installed", "enabled", "disabled", "version"),
                null,
                context -> {
                    Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
                    List<Plugin> sorted = new ArrayList<>(List.of(plugins));
                    sorted.sort(Comparator.comparing(Plugin::getName, String.CASE_INSENSITIVE_ORDER));

                    StringBuilder detail = new StringBuilder();
                    long enabled = sorted.stream().filter(Plugin::isEnabled).count();
                    detail.append(enabled).append(" enabled of ").append(sorted.size()).append(":\n");
                    for (Plugin plugin : sorted) {
                        detail.append(plugin.isEnabled() ? "- " : "- [DISABLED] ")
                                .append(plugin.getName()).append(" v")
                                .append(plugin.getPluginMeta().getVersion()).append('\n');
                    }
                    return ActionResult.report(sorted.size() + " plugin(s) installed.",
                            detail.toString());
                });
    }

    public static Tool pluginInfo() {
        return new ReadOnlyTool(
                "plugin_info",
                "Detailed information about one plugin: version, authors, dependencies, API version "
                        + "and the commands it registers.",
                List.of("plugin", "info", "depends", "dependency", "author", "commands", "conflict"),
                JsonSchema.object("plugin_info")
                        .stringProperty("plugin", "The plugin name as shown by plugin_list.", true)
                        .build(),
                context -> {
                    String name = context.params().requireString("plugin");
                    Plugin plugin = Bukkit.getPluginManager().getPlugin(name);
                    if (plugin == null) {
                        for (Plugin candidate : Bukkit.getPluginManager().getPlugins()) {
                            if (candidate.getName().equalsIgnoreCase(name)) {
                                plugin = candidate;
                                break;
                            }
                        }
                    }
                    if (plugin == null) {
                        throw new ToolException("No plugin named '" + name
                                + "' is installed. Use plugin_list to see what is.", false);
                    }

                    @SuppressWarnings("deprecation")
                    var description = plugin.getDescription();
                    StringBuilder detail = new StringBuilder();
                    detail.append(plugin.getName()).append(" v").append(description.getVersion())
                            .append(plugin.isEnabled() ? " (enabled)" : " (DISABLED)").append('\n');
                    if (!description.getAuthors().isEmpty()) {
                        detail.append("Authors: ")
                                .append(String.join(", ", description.getAuthors())).append('\n');
                    }
                    detail.append("API version: ").append(
                            description.getAPIVersion() == null
                                    ? "legacy (no api-version declared)"
                                    : description.getAPIVersion()).append('\n');
                    if (!description.getDepend().isEmpty()) {
                        detail.append("Hard dependencies: ")
                                .append(String.join(", ", description.getDepend())).append('\n');
                    }
                    if (!description.getSoftDepend().isEmpty()) {
                        detail.append("Soft dependencies: ")
                                .append(String.join(", ", description.getSoftDepend())).append('\n');
                    }
                    if (!description.getCommands().isEmpty()) {
                        detail.append("Commands: ")
                                .append(String.join(", ", description.getCommands().keySet()));
                    }
                    return ActionResult.report("Reported details for plugin " + plugin.getName(),
                            detail.toString());
                });
    }

    public static Tool gameruleList() {
        return new ReadOnlyTool(
                "gamerule_list",
                "List all gamerules for a world with their current values, marking those that differ "
                        + "from the default.",
                List.of("gamerule", "gamerules", "rule", "keepinventory", "mobgriefing", "daylight"),
                JsonSchema.object("gamerule_list")
                        .stringProperty("world", "The world name. Defaults to your current world.", false)
                        .build(),
                context -> {
                    World world = context.resolveWorldOrDefault("world");
                    StringBuilder detail = new StringBuilder();
                    detail.append("Gamerules in ").append(world.getName()).append(":\n");

                    List<String> names = new ArrayList<>(List.of(world.getGameRules()));
                    names.sort(String.CASE_INSENSITIVE_ORDER);
                    for (String ruleName : names) {
                        GameRule<?> rule = GameRuleLookup.resolve(ruleName);
                        if (rule == null) {
                            continue;
                        }
                        Object value = world.getGameRuleValue(rule);
                        Object defaultValue = world.getGameRuleDefault(rule);
                        boolean changed = value != null && !value.equals(defaultValue);
                        detail.append("- ").append(ruleName).append(" = ").append(value)
                                .append(changed ? " (changed from " + defaultValue + ")" : "")
                                .append('\n');
                    }
                    return ActionResult.report("Listed gamerules for " + world.getName(),
                            detail.toString());
                });
    }

    private static final class ReadOnlyTool implements Tool {

        interface Body {
            ActionResult run(ToolContext context) throws ToolException;
        }

        private final String name;
        private final String description;
        private final List<String> keywords;
        private final JsonSchema schema;
        private final Body body;

        ReadOnlyTool(String name, String description, List<String> keywords, JsonSchema schema,
                     Body body) {
            this.name = name;
            this.description = description;
            this.keywords = List.copyOf(keywords);
            this.schema = schema;
            this.body = body;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String description() {
            return description;
        }

        @Override
        public RiskLevel risk() {
            return RiskLevel.READ_ONLY;
        }

        @Override
        public JsonSchema parameterSchema() {
            return schema;
        }

        @Override
        public List<String> keywords() {
            return keywords;
        }

        @Override
        public ActionResult execute(ToolContext context) throws ToolException {
            return body.run(context);
        }
    }

    private static double maxHealth(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        return attribute == null ? 20.0 : attribute.getValue();
    }
}

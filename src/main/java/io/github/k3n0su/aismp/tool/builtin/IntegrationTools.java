package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.PluginIntegrationManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class IntegrationTools {

    private IntegrationTools() {
    }

    public static List<Tool> all(JavaPlugin plugin, PluginIntegrationManager integrations) {
        return List.of(
                integrationList(integrations),
                permissionLookup(integrations),
                playerStateLookup(integrations),
                regionLookup(integrations),
                blockHistory(plugin, integrations),
                mapLink(integrations),
                performanceDetail(integrations));
    }

    public static Tool integrationList(PluginIntegrationManager integrations) {
        return SimpleTool.named("integration_list", RiskLevel.READ_ONLY)
                .describe("List which other plugins are integrated and what they let you do. Use this "
                        + "when asked what you can access, or before telling someone a capability is "
                        + "unavailable.")
                .keywords("integration", "integrations", "plugins", "luckperms", "vault", "essentials",
                        "worldguard", "worldedit", "coreprotect", "placeholderapi", "citizens",
                        "discord", "dynmap", "bluemap", "geyser", "floodgate", "spark", "capability")
                .tier(PermissionTier.MOD)
                .body(context -> {
                    List<Capability> available = integrations.availableCapabilities();
                    StringBuilder detail = new StringBuilder();

                    if (available.isEmpty()) {
                        detail.append("No third-party integrations are available. Everything this "
                                + "plugin does on its own still works.\n");
                    } else {
                        detail.append("Available capabilities:\n");
                        for (Capability capability : available) {
                            detail.append("- ").append(capability.description())
                                    .append(" (via ")
                                    .append(integrations.providerOf(capability).orElse("unknown"))
                                    .append(")\n");
                        }
                    }
                    detail.append("\nPer-plugin status:\n");
                    for (String line : integrations.describeAll()) {
                        detail.append("- ").append(line).append('\n');
                    }

                    return ActionResult.report(integrations.summary(), detail.toString());
                })
                .build();
    }

    public static Tool permissionLookup(PluginIntegrationManager integrations) {
        return SimpleTool.named("permission_lookup", RiskLevel.READ_ONLY)
                .describe("Look up a player's permission groups and directly-assigned nodes. Use this "
                        + "when asked why someone can or cannot do something.")
                .keywords("permission", "permissions", "group", "groups", "rank", "luckperms", "node",
                        "why can", "why cannot", "access", "promoted", "demoted")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("permission_lookup")
                        .stringProperty("player", "The exact name of the online player.", true)
                        .build())
                .examples("{\"player\":\"Steve\"}")
                .body(context -> {
                    requireCapability(integrations, Capability.PERMISSION_LOOKUP,
                            "Reading permission groups needs LuckPerms or Vault");
                    Player player = context.resolvePlayer(context.params().requireString("player"));

                    StringBuilder detail = new StringBuilder();
                    var luckPerms = integrations.luckPerms();
                    if (luckPerms.isAvailable()) {
                        List<String> groups = luckPerms.inheritedGroups(player.getUniqueId());
                        if (groups.isEmpty()) {
                            detail.append("LuckPerms has no loaded data for this player.\n");
                        } else {
                            detail.append("Groups: ").append(String.join(", ", groups)).append('\n');
                        }
                        List<String> nodes = luckPerms.directNodes(player.getUniqueId());
                        if (!nodes.isEmpty()) {
                            detail.append("Directly assigned nodes (")
                                    .append(nodes.size()).append("): ")
                                    .append(String.join(", ", nodes.subList(0, Math.min(20, nodes.size()))))
                                    .append(nodes.size() > 20 ? ", ..." : "").append('\n');
                        }
                    } else if (integrations.vault().hasPermissions()) {
                        integrations.vault().primaryGroup(player).ifPresentOrElse(
                                group -> detail.append("Primary group (via Vault): ")
                                        .append(group).append('\n'),
                                () -> detail.append("Vault could not determine a group.\n"));
                    }

                    detail.append("Operator status: ").append(player.isOp() ? "yes" : "no").append('\n');
                    return ActionResult.report(
                            "Permission information for " + player.getName() + ".",
                            detail.toString());
                })
                .build();
    }

    public static Tool playerStateLookup(PluginIntegrationManager integrations) {
        return SimpleTool.named("player_state_lookup", RiskLevel.READ_ONLY)
                .describe("Look up a player's AFK, mute, jail and vanish state, nickname, homes and "
                        + "balance from other plugins. Use this before muting someone, to check whether "
                        + "they already are.")
                .keywords("afk", "muted", "mute", "jailed", "vanished", "nickname", "nick", "homes",
                        "balance", "money", "economy", "essentials", "state")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("player_state_lookup")
                        .stringProperty("player", "The exact name of the online player.", true)
                        .build())
                .examples("{\"player\":\"Steve\"}")
                .body(context -> {
                    Player player = context.resolvePlayer(context.params().requireString("player"));
                    StringBuilder detail = new StringBuilder();
                    boolean anything = false;

                    var essentials = integrations.essentials();
                    if (essentials.isAvailable()) {
                        detail.append("EssentialsX: ").append(essentials.summarise(player)).append('\n');
                        anything = true;
                    }

                    var vault = integrations.vault();
                    if (vault.hasEconomy()) {
                        vault.balance(player).ifPresent(balance -> {
                            String currency = vault.currencyName();
                            detail.append(String.format(Locale.ROOT, "Balance: %.2f%s%n", balance,
                                    currency.isEmpty() ? "" : " " + currency));
                        });
                        anything = true;
                    }

                    if (integrations.canDetectBedrock()) {
                        boolean bedrock = integrations.isBedrockPlayer(player.getUniqueId());
                        detail.append("Edition: ").append(bedrock ? "Bedrock" : "Java").append('\n');
                        if (bedrock) {
                            detail.append("NOTE: Bedrock players use touch or controller input, so their "
                                    + "click and aim timings are not comparable with Java players'. "
                                    + "Mention this if you discuss their behavioural profile.\n");
                        }
                        anything = true;
                    }

                    if (!anything) {
                        return ActionResult.failed("No plugin on this server can provide extra player "
                                + "state. EssentialsX, Vault or Floodgate would each add some.");
                    }
                    return ActionResult.report("Extra state for " + player.getName() + ".",
                            detail.toString());
                })
                .build();
    }

    public static Tool regionLookup(PluginIntegrationManager integrations) {
        return SimpleTool.named("region_lookup", RiskLevel.READ_ONLY)
                .describe("Find which protected regions cover a player's current position. Use this "
                        + "when a build action failed unexpectedly, or when asked who owns an area.")
                .keywords("region", "regions", "protected", "protection", "worldguard", "claim",
                        "cannot build", "why failed", "owns", "area")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("region_lookup")
                        .stringProperty("player", "The online player whose position to check.", true)
                        .build())
                .examples("{\"player\":\"Steve\"}")
                .body(context -> {
                    requireCapability(integrations, Capability.REGION_LOOKUP,
                            "Region lookup needs WorldGuard");
                    Player player = context.resolvePlayer(context.params().requireString("player"));

                    String description = integrations.worldGuard()
                            .describeProtection(player.getLocation())
                            .orElse("could not be determined");
                    return ActionResult.report(
                            player.getName() + " is " + description + ".",
                            "Checked at their current position in "
                                    + player.getWorld().getName() + ". Region protection is the usual "
                                    + "reason a block change appears to succeed but does not happen.");
                })
                .build();
    }

    public static Tool blockHistory(JavaPlugin plugin, PluginIntegrationManager integrations) {
        return SimpleTool.named("block_history", RiskLevel.PLUGIN_DATA)
                .describe("Look up who recently changed the block a player is looking at. Use this to "
                        + "investigate grief or a missing build.")
                .keywords("grief", "griefed", "who broke", "who placed", "history", "coreprotect",
                        "logs", "rollback", "stole", "destroyed", "missing", "inspect block")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("block_history")
                        .stringProperty("player",
                                "The online player whose line of sight to check.", true)
                        .integerProperty("hours",
                                "How many hours back to search. Defaults to 24.", 1, 24 * 30, false)
                        .build())
                .examples("{\"player\":\"Steve\",\"hours\":6}")
                .body(context -> {
                    requireCapability(integrations, Capability.BLOCK_HISTORY,
                            "Block history needs CoreProtect");
                    Player player = context.resolvePlayer(context.params().requireString("player"));
                    int hours = context.params().intInRange("hours", 24, 1, 24 * 30);

                    var target = onMainThread(plugin, () -> player.getTargetBlockExact(64));
                    if (target == null) {
                        throw ToolException.notPossible(player.getName()
                                + " is not looking at any block within 64 blocks, so there is nothing "
                                + "to look up. Ask them to look directly at it, or say that you need "
                                + "them to.");
                    }

                    List<String> history = integrations.coreProtect().lookup(target, hours * 3600);
                    if (history.isEmpty()) {
                        return ActionResult.report("No history for that block.",
                                "CoreProtect returned nothing for the last " + hours + " hour(s). "
                                        + "Either nothing changed it, or CoreProtect was not logging "
                                        + "that block type.");
                    }

                    StringBuilder detail = new StringBuilder();
                    detail.append("Block: ").append(target.getType().name().toLowerCase(Locale.ROOT))
                            .append(" at ").append(target.getX()).append(", ").append(target.getY())
                            .append(", ").append(target.getZ())
                            .append(" in ").append(target.getWorld().getName()).append('\n');
                    for (String line : history) {
                        detail.append("- ").append(line).append('\n');
                    }
                    return ActionResult.report(
                            history.size() + " recorded change(s) in the last " + hours + " hour(s).",
                            detail.toString());
                })
                .offMainThread()
                .build();
    }

    public static Tool mapLink(PluginIntegrationManager integrations) {
        return SimpleTool.named("map_link", RiskLevel.READ_ONLY)
                .describe("Produce a web-map link showing a player's current position. Use this when "
                        + "asked where someone is in a form staff can open in a browser.")
                .keywords("map", "link", "dynmap", "bluemap", "where is", "location", "url", "browser",
                        "web map", "show me")
                .tier(PermissionTier.MOD)
                .schema(JsonSchema.object("map_link")
                        .stringProperty("player", "The online player to locate.", true)
                        .build())
                .examples("{\"player\":\"Steve\"}")
                .body(context -> {
                    Player player = context.resolvePlayer(context.params().requireString("player"));
                    Location location = player.getLocation();

                    return integrations.mapLink(location)
                            .map(url -> ActionResult.report(
                                    player.getName() + " is at " + describe(location) + ".",
                                    "Web map: " + url))
                            .orElseGet(() -> ActionResult.failed(
                                    "No web-map link is available. This needs Dynmap or BlueMap "
                                            + "installed AND integrations.map-url set in config.yml, "
                                            + "because the map's public address cannot be detected. "
                                            + player.getName() + " is at " + describe(location) + "."));
                })
                .build();
    }

    public static Tool performanceDetail(PluginIntegrationManager integrations) {
        return SimpleTool.named("performance_detail", RiskLevel.READ_ONLY)
                .describe("Get detailed tick-duration and TPS statistics from spark, including the 95th "
                        + "percentile. Use this when asked why the server feels laggy, since the mean "
                        + "hides periodic stalls.")
                .keywords("lag", "lagging", "laggy", "tps", "mspt", "tick", "performance", "stutter",
                        "spike", "slow", "spark", "percentile", "why lag")
                .tier(PermissionTier.MOD)
                .body(context -> {
                    requireCapability(integrations, Capability.PROFILING,
                            "Detailed profiling needs spark");

                    List<String> lines = new ArrayList<>(integrations.spark().ticksPerSecond());
                    lines.addAll(integrations.spark().tickDurations());
                    if (lines.isEmpty()) {
                        return ActionResult.failed("spark is present but returned no statistics.");
                    }

                    StringBuilder detail = new StringBuilder();
                    for (String line : lines) {
                        detail.append("- ").append(line).append('\n');
                    }
                    detail.append("A high 95th percentile with an acceptable mean means the server "
                            + "stalls periodically rather than running slowly, which points at a "
                            + "scheduled task or chunk loading rather than general load.");

                    return ActionResult.report("Detailed performance statistics from spark.",
                            detail.toString());
                })
                .build();
    }

    private static <T> T onMainThread(JavaPlugin plugin, java.util.concurrent.Callable<T> work) {
        try {
            return Bukkit.getScheduler().callSyncMethod(plugin, work)
                    .get(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException
                 | RuntimeException e) {
            return null;
        }
    }

    private static void requireCapability(PluginIntegrationManager integrations,
                                          Capability capability, String requirement) {
        if (!integrations.has(capability)) {
            throw ToolException.notPossible(requirement
                    + ", which is not available on this server. Tell the operator plainly rather than "
                    + "guessing at the answer.");
        }
    }

    private static String describe(Location location) {
        return location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ()
                + " in " + (location.getWorld() == null ? "an unloaded world"
                : location.getWorld().getName());
    }
}

package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.task.ScheduledTaskService;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ServerTools {

    private ServerTools() {
    }

    public static List<Tool> all(ScheduledTaskService tasks) {
        return List.of(
                serverBroadcast(),
                serverSave(),
                serverRestart(tasks),
                serverShutdown(),
                pluginControl(),
                entitySpawn(),
                entityKill(),
                consoleCommand());
    }

    public static Tool serverBroadcast() {
        return SimpleTool.named("server_broadcast", RiskLevel.LOW)
                .describe("Send a message to every player on the server, including a prefix marking it "
                        + "as an announcement.")
                .keywords("broadcast", "announce", "announcement", "tell", "everyone", "all", "notify",
                        "warn", "message")
                .schema(JsonSchema.object("server_broadcast")
                        .stringProperty("message", "The announcement text.", true)
                        .build())
                .body(context -> {
                    String message = context.params().requireString("message");
                    Bukkit.broadcast(Text.prefixed(Text.plain(message)));
                    return ActionResult.success("Broadcast to "
                            + Bukkit.getOnlinePlayers().size() + " player(s): " + message);
                })
                .build();
    }

    public static Tool serverSave() {
        return SimpleTool.named("server_save", RiskLevel.LOW)
                .describe("Save all worlds and player data to disk. Briefly pauses the server while it "
                        + "writes, so avoid running it repeatedly.")
                .keywords("save", "persist", "flush", "backup", "write", "disk")
                .body(context -> {
                    context.requireHealthyTps("save all worlds");

                    int worlds = 0;
                    for (World world : Bukkit.getWorlds()) {
                        world.save();
                        worlds++;
                    }
                    Bukkit.savePlayers();
                    return ActionResult.success("Saved " + worlds + " world(s) and all player data.");
                })
                .build();
    }

    public static Tool serverRestart(ScheduledTaskService tasks) {
        return SimpleTool.named("server_restart", RiskLevel.HIGH)
                .describe("Schedule a server restart after a delay, warning players as it approaches. "
                        + "This is the right tool for 'restart in ten minutes'.")
                .keywords("restart", "reboot", "reload", "schedule", "later", "countdown", "maintenance")
                .schema(JsonSchema.object("server_restart")
                        .stringProperty("delay",
                                "How long until the restart, e.g. '10m', 'ten minutes', '30s'.", true)
                        .stringProperty("reason", "Shown to players in the warnings.", false)
                        .build())
                .examples("{\"delay\":\"10m\",\"reason\":\"Scheduled maintenance\"}")
                .body(context -> {
                    Duration delay = context.params().requireDuration("delay");
                    String reason = context.params().string("reason", "Scheduled restart");

                    if (delay.toSeconds() < 5) {
                        throw new ToolException("A restart delay under 5 seconds gives players no "
                                + "warning. Use server_shutdown if you genuinely mean immediately.");
                    }
                    String id = tasks.scheduleRestart(delay, reason);
                    return ActionResult.successUndoable(
                            "Scheduled a restart in " + Durations.format(delay)
                                    + ". Players will be warned as it approaches. Reason: " + reason,
                            "cancel it with the task id " + id);
                })
                .build();
    }

    public static Tool serverShutdown() {
        return SimpleTool.named("server_shutdown", RiskLevel.DESTRUCTIVE)
                .describe("Stop the server immediately. Every player is disconnected at once with no "
                        + "warning, and the server does not come back unless something restarts it.")
                .keywords("shutdown", "stop", "halt", "kill", "terminate", "down", "close")
                .tier(PermissionTier.OWNER)
                .schema(JsonSchema.object("server_shutdown")
                        .stringProperty("reason", "Recorded in the log and shown to players.", false)
                        .build())
                .body(context -> {
                    String reason = context.params().string("reason", "Shut down by an administrator");
                    Bukkit.broadcast(Text.prefixedMm("<red>Server shutting down: "
                            + Text.escape(reason) + "</red>"));
                    for (World world : Bukkit.getWorlds()) {
                        world.save();
                    }
                    Bukkit.savePlayers();
                    Bukkit.shutdown();
                    return ActionResult.success("Server is shutting down. Reason: " + reason);
                })
                .build();
    }

    public static Tool pluginControl() {
        return SimpleTool.named("plugin_control", RiskLevel.HIGH)
                .describe("Enable or disable an installed plugin. Disabling a plugin others depend on "
                        + "can break them, and disabling this plugin would stop the AI itself.")
                .keywords("plugin", "enable", "disable", "reload", "restart", "turn", "off", "on")
                .schema(JsonSchema.object("plugin_control")
                        .stringProperty("plugin", "The plugin name, as shown by plugin_list.", true)
                        .enumProperty("action", "What to do.", List.of("enable", "disable"), true)
                        .build())
                .body(context -> {
                    String name = context.params().requireString("plugin");
                    String action = context.params().requireString("action").toLowerCase(Locale.ROOT);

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
                    if (plugin.getName().equals("AiSMPHelper")) {
                        throw new ToolException("I cannot disable myself; that would end this request "
                                + "and leave you without the AI to re-enable it.", false);
                    }

                    boolean enable = action.equals("enable");
                    if (enable == plugin.isEnabled()) {
                        return ActionResult.noOp(plugin.getName() + " is already "
                                + (enable ? "enabled" : "disabled") + ".");
                    }
                    if (enable) {
                        Bukkit.getPluginManager().enablePlugin(plugin);
                    } else {
                        Bukkit.getPluginManager().disablePlugin(plugin);
                    }
                    return ActionResult.successUndoable(
                            (enable ? "Enabled " : "Disabled ") + plugin.getName() + ".",
                            "plugin_control with action " + (enable ? "disable" : "enable"));
                })
                .build();
    }

    public static Tool entitySpawn() {
        return SimpleTool.named("entity_spawn", RiskLevel.MEDIUM)
                .describe("Spawn entities at a player's location or at coordinates. Use the entity type "
                        + "name such as zombie, cow, or armor_stand.")
                .keywords("spawn", "summon", "create", "mob", "entity", "zombie", "animal", "create")
                .schema(JsonSchema.object("entity_spawn")
                        .stringProperty("type", "Entity type, e.g. zombie, cow, villager.", true)
                        .integerProperty("amount", "How many to spawn.", 1, 100, false)
                        .stringProperty("at", "A player's name to spawn near. Omit to use coordinates.",
                                false)
                        .stringProperty("world", "World for coordinates.", false)
                        .numberProperty("x", "X coordinate.", null, null, false)
                        .numberProperty("y", "Y coordinate.", null, null, false)
                        .numberProperty("z", "Z coordinate.", null, null, false)
                        .build())
                .examples("{\"type\":\"cow\",\"amount\":3,\"at\":\"Steve\"}")
                .body(context -> {
                    String typeName = context.params().requireString("type");
                    int amount = context.params().intInRange("amount", 1, 1, 100);

                    EntityType type;
                    try {
                        type = EntityType.valueOf(
                                typeName.strip().toUpperCase(Locale.ROOT).replace(' ', '_'));
                    } catch (IllegalArgumentException e) {
                        throw new ToolException("'" + typeName + "' is not a valid entity type. "
                                + "Try zombie, cow, villager, or armor_stand.");
                    }
                    if (!type.isSpawnable()) {
                        throw new ToolException(typeName + " cannot be spawned directly.", false);
                    }

                    Location where = resolveLocation(context);
                    World world = where.getWorld();
                    for (int i = 0; i < amount; i++) {
                        world.spawnEntity(where, type);
                    }
                    return ActionResult.successForWorld(
                            "Spawned " + amount + "x " + type.name().toLowerCase(Locale.ROOT)
                                    + " in " + world.getName() + ".", world.getName());
                })
                .build();
    }

    public static Tool entityKill() {
        return SimpleTool.named("entity_kill", RiskLevel.HIGH)
                .describe("Remove entities of a given type from a world. Use this to clear dropped items "
                        + "or an accumulation of mobs causing lag. Never removes players.")
                .keywords("kill", "clear", "remove", "despawn", "purge", "entities", "mobs", "items",
                        "lag", "cleanup")
                .schema(JsonSchema.object("entity_kill")
                        .stringProperty("type",
                                "Entity type to remove, or 'all' for every non-player entity.", true)
                        .stringProperty("world", "World name. Defaults to your current world.", false)
                        .build())
                .examples("{\"type\":\"item\"}", "{\"type\":\"zombie\",\"world\":\"world\"}")
                .body(context -> {
                    World world = context.resolveWorldOrDefault("world");
                    String typeName = context.params().requireString("type").strip();
                    boolean everything = typeName.equalsIgnoreCase("all");

                    EntityType type = null;
                    if (!everything) {
                        try {
                            type = EntityType.valueOf(
                                    typeName.toUpperCase(Locale.ROOT).replace(' ', '_'));
                        } catch (IllegalArgumentException e) {
                            throw new ToolException("'" + typeName + "' is not a valid entity type. "
                                    + "Use entity_count to see what is present.");
                        }
                        if (type == EntityType.PLAYER) {
                            throw new ToolException("Players are not entities I will remove. "
                                    + "Use player_kick if you mean to disconnect someone.", false);
                        }
                    }

                    int removed = 0;
                    for (Entity entity : world.getEntities()) {
                        if (entity instanceof Player) {
                            continue;
                        }
                        if (everything || entity.getType() == type) {
                            entity.remove();
                            removed++;
                        }
                    }
                    if (removed == 0) {
                        return ActionResult.noOp("There were no matching entities in "
                                + world.getName() + ".");
                    }
                    return ActionResult.successForWorld(
                            "Removed " + removed + " entit" + (removed == 1 ? "y" : "ies")
                                    + " from " + world.getName() + ".", world.getName());
                })
                .build();
    }

    public static Tool consoleCommand() {
        return SimpleTool.named("console_command", RiskLevel.HIGH)
                .describe("Run a raw console command. Use this only when no specific tool exists, for "
                        + "example to drive another plugin. Disabled unless the operator has enabled it.")
                .keywords("command", "console", "run", "execute", "dispatch", "slash")
                .tier(PermissionTier.OWNER)
                .schema(JsonSchema.object("console_command")
                        .stringProperty("command",
                                "The command without a leading slash, e.g. 'lp user Steve info'.", true)
                        .build())
                .examples("{\"command\":\"lp user Steve parent add vip\"}")
                .body(context -> {
                    String command = context.params().requireString("command");

                    var decision = context.security().commandGuard().check(command, context.tier());
                    if (decision.denied()) {
                        return ActionResult.denied(decision.reason());
                    }

                    List<String> output = new ArrayList<>();
                    var sender = Bukkit.createCommandSender(component ->
                            output.add(Text.toPlain(component)));

                    boolean known = Bukkit.dispatchCommand(sender,
                            command.startsWith("/") ? command.substring(1) : command);

                    if (!known) {
                        return ActionResult.failed("The server did not recognise the command '"
                                + command + "'.");
                    }
                    String captured = output.isEmpty()
                            ? "(the command produced no output)"
                            : String.join("\n", output);
                    return new ActionResult(ActionResult.Status.SUCCESS,
                            "Ran: " + command, captured, List.of(), List.of(), null);
                })
                .build();
    }

    private static Location resolveLocation(io.github.k3n0su.aismp.tool.ToolContext context) {
        var params = context.params();
        if (params.has("at")) {
            return context.resolvePlayer(params.requireString("at")).getLocation();
        }
        if (params.has("x") && params.has("y") && params.has("z")) {
            return new Location(context.resolveWorldOrDefault("world"),
                    params.doubleValue("x", 0), params.doubleValue("y", 64),
                    params.doubleValue("z", 0));
        }
        if (context.requester() instanceof Player player) {
            return player.getLocation();
        }
        throw new ToolException("Specify where: either a player name in 'at', or x, y and z "
                + "coordinates. The console has no position of its own.");
    }
}

package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class PlayerTools {

    private PlayerTools() {
    }

    public static List<Tool> all() {
        return List.of(
                playerTeleport(),
                playerGamemode(),
                playerGive(),
                playerHeal(),
                playerFeed(),
                playerClearInventory(),
                playerEffect(),
                playerMessage());
    }

    public static Tool playerTeleport() {
        return SimpleTool.named("player_teleport", RiskLevel.LOW)
                .describe("Teleport players to another player, to a world's spawn, or to exact "
                        + "coordinates. The target 'all' moves every online player.")
                .keywords("teleport", "tp", "move", "bring", "summon", "spawn", "warp", "send")
                .schema(JsonSchema.object("player_teleport")
                        .stringProperty("players",
                                "Player name, a comma-separated list, or 'all' for everyone.", true)
                        .stringProperty("to",
                                "Destination: a player's name, or 'spawn'. Omit if using coordinates.",
                                false)
                        .stringProperty("world",
                                "World for 'spawn' or for coordinates. Defaults to your current world.",
                                false)
                        .numberProperty("x", "X coordinate, if teleporting to a position.", null, null, false)
                        .numberProperty("y", "Y coordinate.", null, null, false)
                        .numberProperty("z", "Z coordinate.", null, null, false)
                        .build())
                .examples("{\"players\":\"all\",\"to\":\"spawn\"}",
                        "{\"players\":\"Steve\",\"to\":\"Notch\"}",
                        "{\"players\":\"Steve\",\"x\":100,\"y\":64,\"z\":-200}")
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    Location destination = resolveDestination(context);

                    List<String> moved = new ArrayList<>(targets.size());
                    for (Player player : targets) {
                        player.teleportAsync(destination);
                        moved.add(player.getName());
                    }

                    String where = String.format(Locale.ROOT, "%s (%.0f, %.0f, %.0f)",
                            destination.getWorld().getName(),
                            destination.getX(), destination.getY(), destination.getZ());
                    return ActionResult.successForPlayers(
                            "Teleported " + moved.size() + " player(s) to " + where + ".", moved);
                })
                .build();
    }

    private static Location resolveDestination(io.github.k3n0su.aismp.tool.ToolContext context) {
        var params = context.params();

        if (params.has("x") && params.has("y") && params.has("z")) {
            World world = context.resolveWorldOrDefault("world");
            return new Location(world,
                    params.doubleValue("x", 0), params.doubleValue("y", 64),
                    params.doubleValue("z", 0));
        }

        String to = params.string("to", "").strip();
        if (to.isEmpty()) {
            throw new ToolException("Specify where to teleport to: a player name, 'spawn', "
                    + "or x, y and z coordinates.");
        }
        if (to.equalsIgnoreCase("spawn")) {
            return context.resolveWorldOrDefault("world").getSpawnLocation();
        }
        return context.resolvePlayer(to).getLocation();
    }

    public static Tool playerGamemode() {
        return SimpleTool.named("player_gamemode", RiskLevel.LOW)
                .describe("Set the game mode of one or more players to survival, creative, adventure "
                        + "or spectator.")
                .keywords("gamemode", "gm", "creative", "survival", "adventure", "spectator", "mode")
                .schema(JsonSchema.object("player_gamemode")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .enumProperty("mode", "The game mode to set.",
                                List.of("survival", "creative", "adventure", "spectator"), true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    GameMode mode = context.params().requireEnum("mode", GameMode.class);

                    List<String> changed = new ArrayList<>();
                    for (Player player : targets) {
                        if (player.getGameMode() != mode) {
                            player.setGameMode(mode);
                            changed.add(player.getName());
                        }
                    }
                    if (changed.isEmpty()) {
                        return ActionResult.noOp("Every target was already in "
                                + mode.name().toLowerCase(Locale.ROOT) + " mode.");
                    }
                    return ActionResult.successForPlayers(
                            "Set " + changed.size() + " player(s) to "
                                    + mode.name().toLowerCase(Locale.ROOT) + " mode.", changed);
                })
                .build();
    }

    public static Tool playerGive() {
        return SimpleTool.named("player_give", RiskLevel.MEDIUM)
                .describe("Give an item to players. Use the Minecraft material name, such as "
                        + "diamond_sword or golden_apple.")
                .keywords("give", "item", "items", "grant", "hand", "sword", "diamond", "reward",
                        "spawn", "material")
                .schema(JsonSchema.object("player_give")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .stringProperty("item",
                                "Material name, e.g. diamond_sword, bread, oak_log.", true)
                        .integerProperty("amount", "How many to give.", 1, 6400, false)
                        .build())
                .examples("{\"players\":\"Steve\",\"item\":\"diamond_sword\"}",
                        "{\"players\":\"all\",\"item\":\"bread\",\"amount\":16}")
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    String itemName = context.params().requireString("item");
                    int amount = context.params().intInRange("amount", 1, 1, 6400);

                    Material material = Material.matchMaterial(itemName);
                    if (material == null || material.isAir()) {
                        throw new ToolException("'" + itemName + "' is not a valid item. Use a Minecraft "
                                + "material name such as diamond_sword or golden_apple.");
                    }
                    if (!material.isItem()) {
                        throw new ToolException("'" + itemName + "' is a block state, not an obtainable "
                                + "item, so it cannot be given.", false);
                    }

                    List<String> given = new ArrayList<>();
                    List<String> overflowed = new ArrayList<>();
                    for (Player player : targets) {
                        var leftover = player.getInventory().addItem(new ItemStack(material, amount));
                        given.add(player.getName());
                        if (!leftover.isEmpty()) {
                            overflowed.add(player.getName());
                        }
                    }
                    if (!overflowed.isEmpty()) {
                        context.note("inventory full, some items not delivered to: "
                                + String.join(", ", overflowed));
                    }
                    return ActionResult.successForPlayers(
                            "Gave " + amount + "x " + material.name().toLowerCase(Locale.ROOT)
                                    + " to " + given.size() + " player(s).", given);
                })
                .build();
    }

    public static Tool playerHeal() {
        return SimpleTool.named("player_heal", RiskLevel.LOW)
                .describe("Restore players to full health, and optionally extinguish them if on fire.")
                .keywords("heal", "health", "hp", "restore", "revive", "hurt", "dying", "fire")
                .schema(JsonSchema.object("player_heal")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    List<String> healed = new ArrayList<>();
                    for (Player player : targets) {
                        AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
                        player.setHealth(maxHealth == null ? 20.0 : maxHealth.getValue());
                        player.setFireTicks(0);
                        healed.add(player.getName());
                    }
                    return ActionResult.successForPlayers(
                            "Healed " + healed.size() + " player(s) to full health.", healed);
                })
                .build();
    }

    public static Tool playerFeed() {
        return SimpleTool.named("player_feed", RiskLevel.LOW)
                .describe("Restore players' hunger and saturation to full.")
                .keywords("feed", "food", "hunger", "starving", "saturation", "eat")
                .schema(JsonSchema.object("player_feed")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    List<String> fed = new ArrayList<>();
                    for (Player player : targets) {
                        player.setFoodLevel(20);
                        player.setSaturation(20f);
                        fed.add(player.getName());
                    }
                    return ActionResult.successForPlayers(
                            "Fed " + fed.size() + " player(s).", fed);
                })
                .build();
    }

    public static Tool playerClearInventory() {
        return SimpleTool.named("player_clear_inventory", RiskLevel.HIGH)
                .describe("Clear players' entire inventory including armour. The items are destroyed and "
                        + "cannot be recovered, so this requires confirmation.")
                .keywords("clear", "inventory", "wipe", "empty", "remove", "items", "delete")
                .schema(JsonSchema.object("player_clear_inventory")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    List<String> cleared = new ArrayList<>();
                    for (Player player : targets) {
                        player.getInventory().clear();
                        player.getInventory().setArmorContents(null);
                        cleared.add(player.getName());
                    }
                    return ActionResult.successForPlayers(
                            "Cleared the inventory of " + cleared.size()
                                    + " player(s). The items are gone permanently.", cleared);
                })
                .build();
    }

    public static Tool playerEffect() {
        return SimpleTool.named("player_effect", RiskLevel.LOW)
                .describe("Apply or remove a potion effect on players, such as speed, regeneration, "
                        + "night_vision or blindness.")
                .keywords("effect", "potion", "buff", "speed", "regeneration", "invisibility",
                        "night_vision", "blindness", "poison", "strength")
                .schema(JsonSchema.object("player_effect")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .stringProperty("effect",
                                "Effect name, e.g. speed, regeneration, night_vision.", true)
                        .integerProperty("amplifier", "Strength, where 0 is level I.", 0, 255, false)
                        .integerProperty("duration_seconds", "How long it lasts.", 1, 1_000_000, false)
                        .booleanProperty("remove", "True to remove the effect instead of applying it.",
                                false)
                        .build())
                .examples("{\"players\":\"Steve\",\"effect\":\"speed\",\"amplifier\":1,"
                        + "\"duration_seconds\":60}")
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    String effectName = context.params().requireString("effect");

                    PotionEffectType type = resolveEffect(effectName);
                    if (type == null) {
                        throw new ToolException("'" + effectName + "' is not a known potion effect. "
                                + "Try speed, regeneration, night_vision, strength, or invisibility.");
                    }

                    boolean remove = context.params().bool("remove", false);
                    int amplifier = context.params().intInRange("amplifier", 0, 0, 255);
                    int seconds = context.params().intInRange("duration_seconds", 60, 1, 1_000_000);

                    List<String> affected = new ArrayList<>();
                    for (Player player : targets) {
                        if (remove) {
                            player.removePotionEffect(type);
                        } else {
                            player.addPotionEffect(new PotionEffect(type, seconds * 20, amplifier));
                        }
                        affected.add(player.getName());
                    }
                    return ActionResult.successForPlayers(
                            (remove ? "Removed " : "Applied ") + type.getKey().getKey()
                                    + (remove ? " from " : " to ") + affected.size() + " player(s)"
                                    + (remove ? "." : " for " + seconds + " seconds."),
                            affected);
                })
                .build();
    }

    private static PotionEffectType resolveEffect(String name) {
        String normalised = name.strip().toLowerCase(Locale.ROOT).replace(' ', '_');
        String canonical = switch (normalised) {
            case "haste" -> "fast_digging";
            case "mining_fatigue" -> "slow_digging";
            case "strength" -> "increase_damage";
            case "resistance" -> "damage_resistance";
            case "jump_boost" -> "jump";
            case "slowness" -> "slow";
            case "nausea" -> "confusion";
            case "instant_health" -> "heal";
            case "instant_damage" -> "harm";
            default -> normalised;
        };
        PotionEffectType byKey = org.bukkit.Registry.EFFECT.get(
                org.bukkit.NamespacedKey.minecraft(canonical));
        if (byKey != null) {
            return byKey;
        }
        for (PotionEffectType candidate : org.bukkit.Registry.EFFECT) {
            if (candidate.getKey().getKey().equalsIgnoreCase(canonical)) {
                return candidate;
            }
        }
        return null;
    }

    public static Tool playerMessage() {
        return SimpleTool.named("player_message", RiskLevel.LOW)
                .describe("Send a chat message to players. Use this to warn, inform, or announce "
                        + "something to the server.")
                .keywords("message", "tell", "say", "announce", "warn", "broadcast", "notify", "chat")
                .schema(JsonSchema.object("player_message")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .stringProperty("message", "The message text.", true)
                        .build())
                .examples("{\"players\":\"all\",\"message\":\"Server restarting in 10 minutes.\"}")
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    String message = context.params().requireString("message");

                    List<String> notified = new ArrayList<>();
                    for (Player player : targets) {
                        player.sendMessage(Text.prefixed(Text.plain(message)));
                        notified.add(player.getName());
                    }
                    return ActionResult.successForPlayers(
                            "Sent the message to " + notified.size() + " player(s).", notified);
                })
                .build();
    }
}

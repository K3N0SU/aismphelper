package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.Text;
import io.papermc.paper.ban.BanListType;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerKickEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class ModerationTools {

    private static final java.util.Set<java.util.UUID> MUTED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final java.util.Set<java.util.UUID> FROZEN =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private ModerationTools() {
    }

    public static List<Tool> all() {
        return List.of(
                playerKick(),
                playerBan(),
                playerUnban(),
                playerMute(),
                playerFreeze());
    }

    public static boolean isMuted(java.util.UUID uuid) {
        return MUTED.contains(uuid);
    }

    public static boolean isFrozen(java.util.UUID uuid) {
        return FROZEN.contains(uuid);
    }

    public static int mutedCount() {
        return MUTED.size();
    }

    public static int frozenCount() {
        return FROZEN.size();
    }

    public static void setFrozen(java.util.UUID uuid, boolean frozen) {
        if (frozen) {
            FROZEN.add(uuid);
        } else {
            FROZEN.remove(uuid);
        }
    }

    public static void clearAll() {
        MUTED.clear();
        FROZEN.clear();
    }

    public static Tool playerKick() {
        return SimpleTool.named("player_kick", RiskLevel.HIGH)
                .describe("Disconnect players from the server with a reason. They can rejoin "
                        + "immediately, so use this for a warning rather than a punishment.")
                .keywords("kick", "disconnect", "remove", "boot", "eject")
                .schema(JsonSchema.object("player_kick")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .stringProperty("reason", "Shown to the player on their disconnect screen.", true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    String reason = context.params().requireString("reason");

                    List<String> kicked = new ArrayList<>();
                    for (Player player : targets) {
                        player.kick(Text.plain(reason), PlayerKickEvent.Cause.PLUGIN);
                        kicked.add(player.getName());
                    }
                    return ActionResult.successForPlayers(
                            "Kicked " + kicked.size() + " player(s): " + String.join(", ", kicked)
                                    + ". They can reconnect at once.", kicked);
                })
                .build();
    }

    public static Tool playerBan() {
        return SimpleTool.named("player_ban", RiskLevel.HIGH)
                .describe("Ban a player from the server, optionally for a limited time. Omit the "
                        + "duration for a permanent ban. Also disconnects them if they are online.")
                .keywords("ban", "punish", "block", "banish", "tempban", "remove", "blacklist")
                .schema(JsonSchema.object("player_ban")
                        .stringProperty("player", "The player's name. Works for offline players too.", true)
                        .stringProperty("reason", "Why they are banned. Shown to them on connect.", true)
                        .stringProperty("duration",
                                "How long, e.g. '7d', '2h', 'one week'. Omit for permanent.", false)
                        .build())
                .examples("{\"player\":\"Griefer\",\"reason\":\"Griefing spawn\",\"duration\":\"7d\"}")
                .body(context -> {
                    String name = context.params().requireString("player");
                    String reason = context.params().requireString("reason");
                    Optional<Duration> duration = context.params().optDuration("duration");

                    var decision = context.security().policy().checkPlayerTarget(name);
                    if (decision.denied()) {
                        throw new ToolException(decision.reason(), false);
                    }

                    var profile = Bukkit.createProfile(name);
                    var banList = Bukkit.getBanList(BanListType.PROFILE);

                    if (banList.isBanned(profile)) {
                        return ActionResult.noOp(name + " is already banned.");
                    }

                    String source = "AiSMPHelper (" + context.requester().getName() + ")";
                    if (duration.isPresent()) {
                        banList.addBan(profile, reason, duration.get(), source);
                    } else {
                        banList.addBan(profile, reason, (Duration) null, source);
                    }

                    Player online = Bukkit.getPlayerExact(name);
                    if (online != null) {
                        online.kick(Text.plain("Banned: " + reason), PlayerKickEvent.Cause.BANNED);
                    }

                    String period = duration.map(d -> "for " + Durations.format(d))
                            .orElse("permanently");
                    return ActionResult.successForPlayers(
                            "Banned " + name + " " + period + ". Reason: " + reason,
                            List.of(name));
                })
                .build();
    }

    public static Tool playerUnban() {
        return SimpleTool.named("player_unban", RiskLevel.MEDIUM)
                .describe("Lift a ban on a player so they can rejoin.")
                .keywords("unban", "pardon", "forgive", "restore", "allow", "reinstate")
                .schema(JsonSchema.object("player_unban")
                        .stringProperty("player", "The banned player's name.", true)
                        .build())
                .body(context -> {
                    String name = context.params().requireString("player");
                    var profile = Bukkit.createProfile(name);
                    var banList = Bukkit.getBanList(BanListType.PROFILE);

                    if (!banList.isBanned(profile)) {
                        return ActionResult.noOp(name + " is not banned.");
                    }
                    banList.pardon(profile);
                    return ActionResult.successForPlayers(
                            "Unbanned " + name + ". They can rejoin now.", List.of(name));
                })
                .build();
    }

    public static Tool playerMute() {
        return SimpleTool.named("player_mute", RiskLevel.HIGH)
                .describe("Prevent players from sending chat messages, or lift an existing mute. "
                        + "Mutes are cleared when the server restarts.")
                .keywords("mute", "silence", "unmute", "chat", "quiet", "spam", "shut")
                .schema(JsonSchema.object("player_mute")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .booleanProperty("muted", "True to mute, false to unmute.", true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    boolean mute = context.params().bool("muted", true);

                    List<String> changed = new ArrayList<>();
                    for (Player player : targets) {
                        boolean altered = mute
                                ? MUTED.add(player.getUniqueId())
                                : MUTED.remove(player.getUniqueId());
                        if (altered) {
                            changed.add(player.getName());
                            player.sendMessage(Text.prefixedMm(mute
                                    ? "<red>You have been muted and cannot use chat.</red>"
                                    : "<green>You can use chat again.</green>"));
                        }
                    }
                    if (changed.isEmpty()) {
                        return ActionResult.noOp("No change: every target was already "
                                + (mute ? "muted" : "unmuted") + ".");
                    }
                    return ActionResult.successForPlayers(
                            (mute ? "Muted " : "Unmuted ") + changed.size() + " player(s): "
                                    + String.join(", ", changed)
                                    + (mute ? ". The mute lapses on restart." : "."),
                            changed);
                })
                .build();
    }

    public static Tool playerFreeze() {
        return SimpleTool.named("player_freeze", RiskLevel.HIGH)
                .describe("Stop players from moving, so a moderator can talk to them or observe them. "
                        + "Freezes are cleared when the server restarts.")
                .keywords("freeze", "hold", "stop", "immobilise", "immobilize", "unfreeze", "still",
                        "investigate")
                .schema(JsonSchema.object("player_freeze")
                        .stringProperty("players", "Player name, comma-separated list, or 'all'.", true)
                        .booleanProperty("frozen", "True to freeze, false to release.", true)
                        .build())
                .body(context -> {
                    List<Player> targets = context.resolvePlayers(
                            context.params().requireString("players"));
                    boolean freeze = context.params().bool("frozen", true);

                    List<String> changed = new ArrayList<>();
                    for (Player player : targets) {
                        boolean altered = freeze
                                ? FROZEN.add(player.getUniqueId())
                                : FROZEN.remove(player.getUniqueId());
                        if (altered) {
                            changed.add(player.getName());
                            player.sendMessage(Text.prefixedMm(freeze
                                    ? "<red>You have been frozen by a moderator. Please wait.</red>"
                                    : "<green>You can move again.</green>"));
                        }
                    }
                    if (changed.isEmpty()) {
                        return ActionResult.noOp("No change: every target was already "
                                + (freeze ? "frozen" : "free") + ".");
                    }
                    return ActionResult.successForPlayers(
                            (freeze ? "Froze " : "Released ") + changed.size() + " player(s): "
                                    + String.join(", ", changed) + ".", changed);
                })
                .build();
    }
}

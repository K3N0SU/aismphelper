package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.command.AiCommand;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public final class WatchCommand implements SubCommand {

    private final BehaviorManager behavior;
    private final Supplier<AiConfig> config;

    public WatchCommand(BehaviorManager behavior, Supplier<AiConfig> config) {
        this.behavior = behavior;
        this.config = config;
    }

    @Override
    public String name() {
        return "watch";
    }

    @Override
    public String permission() {
        return "aismp.watch";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Analyse a player more frequently while you observe them, or stop watching.";
    }

    @Override
    public String usage() {
        return "watch [list | <player> | stop <player>]";
    }

    @Override
    public int fixedArity() {
        return 2;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (!config.get().behavior().enabled()) {
            ctx.replyError("Behavioural analysis is disabled. Set behavior.enabled to true in config.yml.");
            return;
        }

        String first = ctx.argLower(0);
        switch (first) {
            case "", "list" -> listWatched(ctx);
            case "stop", "off", "clear" -> stopWatching(ctx);
            default -> startWatching(ctx, ctx.arg(0));
        }
    }

    private void listWatched(CommandContext ctx) {
        List<UUID> watched = new ArrayList<>(behavior.watchedPlayers());
        if (watched.isEmpty()) {
            ctx.replyMm("<gray>Nobody is being watched.</gray>");
            ctx.replyRaw("  <dark_gray>Use <white>/ai watch <player></white> to raise their "
                    + "analysis cadence while you observe them.</dark_gray>");
            return;
        }

        ctx.replyMm("<bold>Watching</bold> <dark_gray>(" + watched.size() + ")</dark_gray>");
        for (UUID playerId : watched) {
            Player player = Bukkit.getPlayer(playerId);
            String name = player != null ? player.getName() : describeOffline(playerId);
            String confidence = behavior.profile(playerId)
                    .map(AnomalyProfile::confidencePercent)
                    .orElse("not yet analysed");

            ctx.replyRaw("  " + (player == null ? "<dark_gray>" : "<white>") + Text.escape(name)
                    + (player == null ? " (offline)</dark_gray>" : "</white>")
                    + " <dark_gray>" + confidence + "</dark_gray>");
        }
        ctx.replyRaw("  <dark_gray>Stop with <white>/ai watch stop <player></white>.</dark_gray>");
    }

    private void startWatching(CommandContext ctx, String name) {
        Player player = resolve(name);
        if (player == null) {
            ctx.replyError("No player named '" + Text.escape(name) + "' is online. "
                    + "Watching only affects players currently connected.");
            return;
        }

        if (behavior.isWatched(player.getUniqueId())) {
            ctx.replyMm("<gray>" + Text.escape(player.getName())
                    + " is already being watched.</gray>");
            return;
        }

        behavior.watch(player.getUniqueId(), true);
        ctx.replySuccess("Now watching " + Text.escape(player.getName()) + ".");
        ctx.replyRaw("  <dark_gray>Analysed every "
                + config.get().behavior().watchInterval().toSeconds() + "s instead of every "
                + config.get().behavior().analysisInterval().toSeconds()
                + "s. Same metrics, same threshold, no extra suspicion - their profile just reacts "
                + "faster.</dark_gray>");
        ctx.replyRaw("  <dark_gray>Read the figures with <white>/ai inspect "
                + Text.escape(player.getName()) + " detail</white>.</dark_gray>");
    }

    private void stopWatching(CommandContext ctx) {
        String name = ctx.arg(1);
        if (name.isBlank()) {
            ctx.replyError("Usage: /ai watch stop <player>");
            return;
        }

        Player online = resolve(name);
        if (online != null) {
            if (!behavior.isWatched(online.getUniqueId())) {
                ctx.replyMm("<gray>" + Text.escape(online.getName())
                        + " was not being watched.</gray>");
                return;
            }
            behavior.watch(online.getUniqueId(), false);
            ctx.replySuccess("Stopped watching " + Text.escape(online.getName()) + ".");
            return;
        }

        for (UUID playerId : behavior.watchedPlayers()) {
            OfflinePlayer offline = Bukkit.getOfflinePlayer(playerId);
            if (name.equalsIgnoreCase(offline.getName())) {
                behavior.watch(playerId, false);
                ctx.replySuccess("Stopped watching " + Text.escape(name) + " (offline).");
                return;
            }
        }
        ctx.replyError("Nobody named '" + Text.escape(name) + "' is being watched.");
    }

    private static Player resolve(String name) {
        Player exact = Bukkit.getPlayerExact(name);
        return exact != null ? exact : Bukkit.getPlayer(name);
    }

    private static String describeOffline(UUID playerId) {
        String name = Bukkit.getOfflinePlayer(playerId).getName();
        return name != null ? name : playerId.toString().substring(0, 8);
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        if (ctx.argCount() <= 1) {
            List<String> options = new ArrayList<>(AiCommand.visiblePlayerNames(ctx.sender()));
            options.add("list");
            options.add("stop");
            return options;
        }
        if (ctx.argCount() == 2 && ctx.argLower(0).equals("stop")) {
            List<String> watched = new ArrayList<>();
            for (UUID playerId : behavior.watchedPlayers()) {
                watched.add(describeOffline(playerId));
            }
            return watched;
        }
        return List.of();
    }
}

package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.command.AiCommand;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.behavior.score.MetricDeviation;
import io.github.k3n0su.aismp.behavior.baseline.SessionComparator;
import io.github.k3n0su.aismp.behavior.baseline.SessionRecord;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.Supplier;

public final class InspectCommand implements SubCommand {

    private final BehaviorManager behavior;
    private final Supplier<AiConfig> config;
    private final org.bukkit.plugin.java.JavaPlugin plugin;
    private final io.github.k3n0su.aismp.execution.AsyncWorkers workers;

    public InspectCommand(BehaviorManager behavior, Supplier<AiConfig> config,
                          org.bukkit.plugin.java.JavaPlugin plugin,
                          io.github.k3n0su.aismp.execution.AsyncWorkers workers) {
        this.behavior = behavior;
        this.config = config;
        this.plugin = plugin;
        this.workers = workers;
    }

    @Override
    public String name() {
        return "inspect";
    }

    @Override
    public String permission() {
        return "aismp.inspect";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Show a player's behavioural profile and how it compares to their own history.";
    }

    @Override
    public String usage() {
        return "inspect <player> [detail|sessions]";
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

        String name = ctx.arg(0);
        if (name.isBlank()) {
            ctx.replyError("Usage: /ai inspect <player>");
            return;
        }

        Player player = Bukkit.getPlayerExact(name);
        if (player == null) {
            player = Bukkit.getPlayer(name);
        }
        if (player == null) {
            ctx.replyError("No player named '" + Text.escape(name) + "' is online. "
                    + "Behavioural analysis only covers players currently connected.");
            return;
        }

        var maybeProfile = behavior.profile(player.getUniqueId());
        if (maybeProfile.isEmpty()) {
            ctx.replyMm("<gray>No profile for <white>" + Text.escape(player.getName())
                    + "</white> yet.</gray>");
            ctx.replyRaw("  <dark_gray>Analysis runs every "
                    + config.get().behavior().analysisInterval().toSeconds()
                    + " seconds. Use <white>/ai analyze " + Text.escape(player.getName())
                    + "</white> to run one now.</dark_gray>");
            return;
        }

        if (ctx.argLower(1).startsWith("s")) {
            showSessions(ctx, player.getUniqueId(), player.getName());
            return;
        }

        AnomalyProfile profile = maybeProfile.get();
        boolean detailed = ctx.argLower(1).startsWith("d");
        int minimumSamples = config.get().behavior().minSamplesPerMetric();

        ctx.replyMm("<bold>" + Text.escape(profile.playerName()) + "</bold>");

        ctx.replyRaw("  <dark_gray>Behaviour unusual for them:</dark_gray> "
                + colourConfidence(profile.confidence()) + " " + profile.confidencePercent()
                + "</white>");
        ctx.replyRaw("  <dark_gray>Baseline:</dark_gray> <gray>"
                + Text.escape(profile.baselineNote()) + "</gray>");

        if (profile.reasons().isEmpty()) {
            ctx.replyRaw("  <green>Nothing unusual compared with their own history.</green>");
        } else {
            ctx.replyRaw("<dark_gray>Findings</dark_gray>");
            for (String reason : profile.reasons()) {
                ctx.replyRaw("  <yellow>-</yellow> <gray>" + Text.escape(reason) + "</gray>");
            }
        }

        if (!profile.caveats().isEmpty()) {
            ctx.replyRaw("<dark_gray>Read this before acting</dark_gray>");
            for (String caveat : profile.caveats()) {
                ctx.replyRaw("  <red>-</red> <gray>" + Text.escape(caveat) + "</gray>");
            }
        }

        ctx.replyRaw("<dark_gray>Recommended</dark_gray> <white>"
                + Text.escape(profile.recommendation()) + "</white>");

        if (!detailed) {
            ctx.replyRaw("  <dark_gray>Use <white>/ai inspect "
                    + Text.escape(profile.playerName())
                    + " detail</white> for the metric table.</dark_gray>");
            return;
        }

        ctx.replyRaw("<dark_gray>Metrics</dark_gray>");
        List<MetricDeviation> deviations = profile.deviations();

        for (MetricDeviation deviation : deviations) {
            if (deviation.isContributing()) {
                String colour = deviation.isNotable() ? "<yellow>" : "<dark_gray>";
                ctx.replyRaw("  " + colour + Text.escape(deviation.toTableRow()) + "</"
                        + colour.substring(1));
            }
        }
        long gated = deviations.stream().filter(d -> !d.isContributing()).count();
        if (gated > 0) {
            ctx.replyRaw("  <dark_gray>" + gated
                    + " metric(s) not measured or not yet usable:</dark_gray>");
            for (MetricDeviation deviation : deviations) {
                if (!deviation.isContributing()) {
                    ctx.replyRaw("    <dark_gray>" + Text.escape(deviation.toTableRow())
                            + "</dark_gray>");
                }
            }
        }
    }

    private void showSessions(CommandContext ctx, java.util.UUID playerId, String name) {
        ctx.replyMm("<gray>Reading session history...</gray>");

        workers.io().execute(() -> {
            List<SessionRecord> history = behavior.sessionHistory(playerId);
            SessionComparator.Comparison comparison = SessionComparator.compareLatest(history);

            reply(() -> {
                ctx.replyMm("<bold>" + Text.escape(name) + "</bold> <dark_gray>- "
                        + history.size() + " stored session(s)</dark_gray>");

                if (history.isEmpty()) {
                    ctx.replyRaw("  <dark_gray>No sessions are on record yet. A session is stored when "
                            + "the player disconnects, and only if it lasted at least "
                            + (SessionRecord.MINIMUM_USEFUL_MS / 60_000)
                            + " minutes.</dark_gray>");
                    return;
                }

                ctx.replyRaw("<dark_gray>Sessions, newest first</dark_gray>");
                int shown = 0;
                for (int i = history.size() - 1; i >= 0 && shown < 10; i--, shown++) {
                    SessionRecord record = history.get(i);
                    ctx.replyRaw("  " + (record.wasFlagged() ? "<yellow>" : "<dark_gray>")
                            + Text.escape(record.describe())
                            + (record.wasFlagged() ? "</yellow>" : "</dark_gray>"));
                }

                ctx.replyRaw("<dark_gray>Compared with their earlier sessions</dark_gray>");
                ctx.replyRaw("  <dark_gray>" + Text.escape(comparison.note()) + "</dark_gray>");

                List<SessionComparator.MetricShift> shifts = comparison.notableShifts();
                if (shifts.isEmpty()) {
                    ctx.replyRaw("  <green>Nothing changed noticeably between this session and their "
                            + "earlier ones.</green>");
                    return;
                }
                for (SessionComparator.MetricShift shift : shifts) {
                    ctx.replyRaw("  " + (shift.persisted() ? "<yellow>-" : "<dark_gray>-") + "</"
                            + (shift.persisted() ? "yellow" : "dark_gray") + "> <gray>"
                            + Text.escape(shift.describe()) + "</gray>");
                }
                ctx.replyRaw(comparison.hasPersistentChange()
                        ? "  <dark_gray>A change that persisted across sessions is more meaningful than "
                        + "one unusual evening, but it is still not evidence of cheating.</dark_gray>"
                        : "  <dark_gray>Every change is confined to this session, which most often means "
                        + "new equipment, lag, or simply a different sort of evening.</dark_gray>");
            });
        });
    }

    private void reply(Runnable work) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            org.bukkit.Bukkit.getScheduler().runTask(plugin, work);
        } catch (IllegalStateException | IllegalArgumentException ignored) {
        }
    }

    private static String colourConfidence(double confidence) {
        if (confidence >= 0.8) {
            return "<red><bold>";
        }
        if (confidence >= 0.6) {
            return "<yellow><bold>";
        }
        if (confidence >= 0.4) {
            return "<gold>";
        }
        return "<green>";
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        if (ctx.argCount() <= 1) {
            return AiCommand.visiblePlayerNames(ctx.sender());
        }
        return ctx.argCount() == 2 ? List.of("detail", "sessions") : List.of();
    }
}

package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.behavior.score.AnomalyScorer;
import io.github.k3n0su.aismp.command.AiCommand;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.Supplier;

public final class AnalyzeCommand implements SubCommand {

    private final BehaviorManager behavior;
    private final Supplier<AiConfig> config;

    public AnalyzeCommand(BehaviorManager behavior, Supplier<AiConfig> config) {
        this.behavior = behavior;
        this.config = config;
    }

    @Override
    public String name() {
        return "analyze";
    }

    @Override
    public List<String> aliases() {
        return List.of("analyse");
    }

    @Override
    public String permission() {
        return "aismp.analyze";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Run a behavioural analysis pass now, instead of waiting for the schedule.";
    }

    @Override
    public String usage() {
        return "analyze [player|all]";
    }

    @Override
    public int fixedArity() {
        return 1;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (!config.get().behavior().enabled()) {
            ctx.replyError("Behavioural analysis is disabled. Set behavior.enabled to true in config.yml.");
            return;
        }

        String target = ctx.arg(0);

        if (target.isBlank() || target.equalsIgnoreCase("all")) {
            int analysed = behavior.analyseAllNow();
            if (analysed == 0) {
                ctx.replyMm("<gray>No players are being tracked, so there is nothing to analyse.</gray>");
                return;
            }
            ctx.replySuccess("Analysing " + analysed + " player(s).");
            listProfiles(ctx);
            return;
        }

        Player player = Bukkit.getPlayerExact(target);
        if (player == null) {
            player = Bukkit.getPlayer(target);
        }
        if (player == null) {
            ctx.replyError("No player named '" + Text.escape(target) + "' is online.");
            return;
        }
        behavior.analyseNow(player.getUniqueId());
        ctx.replySuccess("Analysing " + Text.escape(player.getName()) + ".");
        ctx.replyRaw("  <dark_gray>Use <white>/ai inspect " + Text.escape(player.getName())
                + "</white> for the result.</dark_gray>");
    }

    private void listProfiles(CommandContext ctx) {
        List<AnomalyProfile> profiles = behavior.allProfiles();
        if (profiles.isEmpty()) {
            ctx.replyRaw("  <dark_gray>No profiles computed yet. Players need a little activity "
                    + "before anything can be measured.</dark_gray>");
            return;
        }
        double threshold = config.get().alerts().minConfidence();

        for (AnomalyProfile profile : profiles) {
            String colour = profile.confidence() >= threshold ? "<yellow>" : "<dark_gray>";
            ctx.replyRaw("  " + colour + Text.escape(AnomalyScorer.summarise(profile))
                    + "</" + colour.substring(1));
        }
        long flagged = profiles.stream().filter(p -> p.confidence() >= threshold).count();
        ctx.replyRaw("  <dark_gray>" + flagged + " of " + profiles.size()
                + " above the " + String.format(java.util.Locale.ROOT, "%.0f%%", threshold * 100)
                + " alerting threshold.</dark_gray>");
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        if (ctx.argCount() <= 1) {
            List<String> options = new java.util.ArrayList<>(AiCommand.visiblePlayerNames(ctx.sender()));
            options.add("all");
            return options;
        }
        return List.of();
    }
}

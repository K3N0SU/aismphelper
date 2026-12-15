package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.command.AiCommand;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.memory.MemoryManager;
import io.github.k3n0su.aismp.memory.MemoryRecord;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Durations;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

public final class MemoryCommand implements SubCommand {

    private static final int MAX_LISTED = 15;

    private final MemoryManager memory;
    private final BehaviorManager behavior;
    private final Supplier<AiConfig> config;

    public MemoryCommand(MemoryManager memory, BehaviorManager behavior, Supplier<AiConfig> config) {
        this.memory = memory;
        this.behavior = behavior;
        this.config = config;
    }

    @Override
    public String name() {
        return "memory";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String permission() {
        return "aismp.memory";
    }

    @Override
    public String description() {
        return "Inspect what the AI remembers, search it, and forget entries or player baselines.";
    }

    @Override
    public String usage() {
        return "memory [list | about <subject> | search <text> | baselines | forget <subject> "
                + "| forget-baseline <player>]";
    }

    @Override
    public int fixedArity() {
        return 2;
    }

    @Override
    public boolean greedyTail() {
        return true;
    }

    @Override
    public void execute(CommandContext ctx) {
        switch (ctx.argLower(0)) {
            case "", "list" -> listMemories(ctx);
            case "about" -> listAbout(ctx);
            case "search", "recall" -> search(ctx);
            case "baselines", "baseline" -> listBaselines(ctx);
            case "forget" -> forget(ctx);
            case "forget-baseline", "forgetbaseline" -> forgetBaseline(ctx);
            default -> {
                ctx.replyError("Unknown option '" + Text.escape(ctx.arg(0)) + "'.");
                ctx.replyRaw("  <dark_gray>/ai " + usage() + "</dark_gray>");
            }
        }
    }

    private void listMemories(CommandContext ctx) {
        if (!config.get().memory().enabled()) {
            ctx.replyMm("<gray>Memory is disabled in configuration, so the AI remembers nothing "
                    + "between requests.</gray>");
            return;
        }

        List<MemoryRecord> all = memory.all();
        ctx.replyMm("<bold>Memory</bold> <dark_gray>(" + all.size() + " of "
                + config.get().memory().maxRecords() + " records)</dark_gray>");

        if (memory.isReadOnly()) {
            ctx.replyRaw("  <red>The memory file could not be written, so the store is read-only. "
                    + "Nothing new is being saved. Check the console.</red>");
        }
        ctx.replyRaw("  <dark_gray>Recall</dark_gray> "
                + (memory.countWithEmbeddings() > 0
                ? "<green>semantic + keyword</green> <dark_gray>(" + memory.countWithEmbeddings()
                + " embedded)</dark_gray>"
                : "<gray>keyword only</gray> <dark_gray>(no embeddings; set memory.embeddings "
                + "and pull an embedding model to enable semantic recall)</dark_gray>"));

        if (all.isEmpty()) {
            ctx.replyRaw("  <dark_gray>Nothing remembered yet. Tell the AI something worth keeping, "
                    + "such as \"remember that the shop world is protected\".</dark_gray>");
            return;
        }
        renderRecords(ctx, all);
    }

    private void listAbout(CommandContext ctx) {
        String subject = ctx.joinFrom(1);
        if (subject.isBlank()) {
            ctx.replyError("Usage: /ai memory about <subject>");
            return;
        }
        List<MemoryRecord> found = memory.about(subject);
        if (found.isEmpty()) {
            ctx.replyMm("<gray>Nothing remembered about <white>" + Text.escape(subject)
                    + "</white>.</gray>");
            return;
        }
        ctx.replyMm("<bold>Memory about " + Text.escape(subject) + "</bold> <dark_gray>("
                + found.size() + ")</dark_gray>");
        renderRecords(ctx, found);
    }

    private void search(CommandContext ctx) {
        String query = ctx.joinFrom(1);
        if (query.isBlank()) {
            ctx.replyError("Usage: /ai memory search <text>");
            return;
        }

        List<String> recalled = memory.recall(query);
        if (recalled.isEmpty()) {
            ctx.replyMm("<gray>Nothing would be recalled for that request.</gray>");
            return;
        }
        ctx.replyMm("<bold>Would be recalled</bold> <dark_gray>(" + recalled.size()
                + ", in this order)</dark_gray>");
        for (String line : recalled) {
            ctx.replyRaw("  <gray>- " + Text.escape(line) + "</gray>");
        }
    }

    private void listBaselines(CommandContext ctx) {
        int stored = behavior.store().countStored();
        ctx.replyMm("<bold>Behavioural baselines</bold> <dark_gray>(" + stored
                + " on disk, " + behavior.trackedPlayers() + " tracked now)</dark_gray>");
        ctx.replyRaw("  <dark_gray>These are measured statistics, not remembered sentences. Deleting "
                + "one discards that player's whole history and starts them from nothing.</dark_gray>");

        if (behavior.trackedPlayers() == 0) {
            return;
        }
        ctx.replyRaw("  <dark_gray>Currently tracked</dark_gray>");
        int shown = 0;
        for (var profile : behavior.allProfiles()) {
            if (shown++ >= MAX_LISTED) {
                ctx.replyRaw("    <dark_gray>... and " + (behavior.trackedPlayers() - MAX_LISTED)
                        + " more</dark_gray>");
                break;
            }
            ctx.replyRaw("    <gray>" + Text.escape(profile.playerName()) + "</gray> <dark_gray>"
                    + profile.confidencePercent() + ", " + Text.escape(profile.baselineNote())
                    + "</dark_gray>");
        }
    }

    private void forget(CommandContext ctx) {
        if (!ctx.has("aismp.memory.forget")) {
            ctx.replyError("Forgetting needs aismp.memory.forget.");
            return;
        }
        String subject = ctx.joinFrom(1);
        if (subject.isBlank()) {
            ctx.replyError("Usage: /ai memory forget <subject>, or an exact record id.");
            return;
        }

        if (memory.forgetById(subject)) {
            ctx.replySuccess("Forgot record " + Text.escape(subject) + ".");
            return;
        }

        int removed = memory.forget(subject);
        if (removed == 0) {
            ctx.replyError("Nothing remembered about '" + Text.escape(subject)
                    + "', and no record has that id.");
            return;
        }
        ctx.replySuccess("Forgot " + removed + " record(s) about "
                + Text.escape(subject) + ".");
    }

    private void forgetBaseline(CommandContext ctx) {
        if (!ctx.has("aismp.memory.forget")) {
            ctx.replyError("Deleting a baseline needs aismp.memory.forget.");
            return;
        }
        String name = ctx.arg(1);
        if (name.isBlank()) {
            ctx.replyError("Usage: /ai memory forget-baseline <player>");
            return;
        }

        UUID playerId = resolveId(name);
        if (playerId == null) {
            ctx.replyError("Could not identify a player named '" + Text.escape(name)
                    + "'. They must have joined this server at least once.");
            return;
        }

        String cost = behavior.baseline(playerId)
                .map(baseline -> baseline.sessionCount() + " session(s) of history")
                .orElse("their stored history");

        if (!behavior.forget(playerId)) {
            ctx.replyError("No baseline exists for " + Text.escape(name) + ", so nothing was deleted.");
            return;
        }
        ctx.replySuccess("Deleted the baseline for " + Text.escape(name) + ", discarding " + cost + ".");
        ctx.replyRaw("  <dark_gray>They start from nothing, so their profile will be provisional and "
                + "unable to flag anything for a while. That is correct, not a fault.</dark_gray>");
    }

    private void renderRecords(CommandContext ctx, List<MemoryRecord> records) {
        List<MemoryRecord> sorted = new ArrayList<>(records);
        sorted.sort(java.util.Comparator.comparingLong(MemoryRecord::createdAtEpochMs).reversed());

        int shown = 0;
        for (MemoryRecord record : sorted) {
            if (shown++ >= MAX_LISTED) {
                ctx.replyRaw("  <dark_gray>... and " + (sorted.size() - MAX_LISTED)
                        + " more. Narrow it with <white>/ai memory about <subject></white>."
                        + "</dark_gray>");
                break;
            }
            ctx.replyRaw("  <dark_gray>[" + record.id() + "]</dark_gray> <gray>"
                    + Text.escape(record.content()) + "</gray>");
            ctx.replyRaw("    <dark_gray>"
                    + record.kind().name().toLowerCase(Locale.ROOT).replace('_', ' ')
                    + (record.subject().isBlank() ? "" : " about " + Text.escape(record.subject()))
                    + ", from " + Text.escape(record.author())
                    + ", " + age(record.createdAtEpochMs())
                    + ", recalled " + record.useCount() + " time(s)</dark_gray>");
        }
    }

    private static String age(long epochMs) {
        long ageMs = Math.max(0, System.currentTimeMillis() - epochMs);
        return ageMs < 60_000 ? "just now" : Durations.format(Duration.ofMillis(ageMs)) + " ago";
    }

    private static UUID resolveId(String name) {
        var online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(name);
        return offline.hasPlayedBefore() ? offline.getUniqueId() : null;
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        if (ctx.argCount() <= 1) {
            return List.of("list", "about", "search", "baselines", "forget", "forget-baseline");
        }
        if (ctx.argCount() == 2 && ctx.argLower(0).equals("forget-baseline")) {
            return AiCommand.visiblePlayerNames(ctx.sender());
        }
        if (ctx.argCount() == 2 && ctx.argLower(0).equals("forget")) {
            List<String> ids = new ArrayList<>();
            for (MemoryRecord record : memory.all()) {
                ids.add(record.id());
            }
            return ids;
        }
        return List.of();
    }
}

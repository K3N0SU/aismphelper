package io.github.k3n0su.aismp.command.sub;

import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.audit.AuditEvent;
import io.github.k3n0su.aismp.audit.AuditLog;
import io.github.k3n0su.aismp.behavior.BehaviorManager;
import io.github.k3n0su.aismp.behavior.score.AnomalyProfile;
import io.github.k3n0su.aismp.command.AiCommand;
import io.github.k3n0su.aismp.command.CommandContext;
import io.github.k3n0su.aismp.command.SubCommand;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.execution.AsyncWorkers;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.PromptSanitizer;
import io.github.k3n0su.aismp.util.Ids;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class ExplainCommand implements SubCommand {

    private static final int MAX_REPLY_TOKENS = 400;

    private static final String SYSTEM_PROMPT = """
            You are explaining a behavioural analysis report to a Minecraft server moderator.

            Rules you must follow:
            - Explain what the numbers mean in plain language. Do not invent findings that are not in the report.
            - The confidence figure means "unusual compared with this player's own past behaviour". It is NOT a
              probability of cheating. Say so if you quote it.
            - If the report lists caveats, you must mention them. They are not optional context.
            - Never recommend punishing, banning, kicking or muting anyone. Recommend observation only.
            - If the report says the baseline is provisional, lead with that: there is little history to compare
              against, so the figure means very little.
            - Be brief. Four sentences at most unless asked a specific question.
            """;

    private final JavaPlugin plugin;
    private final BehaviorManager behavior;
    private final LocalModelConnector connector;
    private final AsyncWorkers workers;
    private final AuditLog audit;
    private final Supplier<AiConfig> config;

    public ExplainCommand(JavaPlugin plugin, BehaviorManager behavior, LocalModelConnector connector,
                          AsyncWorkers workers, AuditLog audit, Supplier<AiConfig> config) {
        this.plugin = plugin;
        this.behavior = behavior;
        this.connector = connector;
        this.workers = workers;
        this.audit = audit;
        this.config = config;
    }

    @Override
    public String name() {
        return "explain";
    }

    @Override
    public String permission() {
        return "aismp.explain";
    }

    @Override
    public PermissionTier requiredTier() {
        return PermissionTier.MOD;
    }

    @Override
    public String description() {
        return "Ask the AI to explain a player's behavioural profile in plain language.";
    }

    @Override
    public String usage() {
        return "explain <player> [question]";
    }

    @Override
    public int fixedArity() {
        return 1;
    }

    @Override
    public boolean greedyTail() {
        return true;
    }

    @Override
    public void execute(CommandContext ctx) {
        if (!config.get().behavior().enabled()) {
            ctx.replyError("Behavioural analysis is disabled. Set behavior.enabled to true in config.yml.");
            return;
        }

        String name = ctx.arg(0);
        if (name.isBlank()) {
            ctx.replyError("Usage: /ai explain <player> [question]");
            return;
        }

        Player player = Bukkit.getPlayerExact(name);
        if (player == null) {
            player = Bukkit.getPlayer(name);
        }
        if (player == null) {
            ctx.replyError("No player named '" + Text.escape(name) + "' is online.");
            return;
        }

        AnomalyProfile profile = behavior.profile(player.getUniqueId()).orElse(null);
        if (profile == null) {
            ctx.replyMm("<gray>No profile for <white>" + Text.escape(player.getName())
                    + "</white> yet, so there is nothing to explain.</gray>");
            ctx.replyRaw("  <dark_gray>Use <white>/ai analyze " + Text.escape(player.getName())
                    + "</white> to run an analysis now.</dark_gray>");
            return;
        }

        if (profile.reasons().isEmpty()) {
            ctx.replyMm("<green>Nothing to explain: " + Text.escape(profile.playerName())
                    + " is playing consistently with their own history.</green>");
            ctx.replyRaw("  <dark_gray>" + Text.escape(profile.baselineNote()) + "</dark_gray>");
            return;
        }

        String question = ctx.joinFrom(1);
        dispatch(ctx, profile, question);
    }

    private void dispatch(CommandContext ctx, AnomalyProfile profile, String question) {
        AiConfig cfg = config.get();
        CommandSender sender = ctx.sender();
        String requestId = Ids.requestId();
        String senderName = ctx.senderName();
        String tier = ctx.tier().label();

        StringBuilder prompt = new StringBuilder();
        prompt.append(profile.toPromptDigest(1800));

        if (!question.isBlank()) {
            String nonce = PromptSanitizer.newNonce();
            prompt.append("\n\n").append(PromptSanitizer.untrustedContentInstruction(nonce));
            prompt.append("\nThe moderator asks:\n")
                    .append(PromptSanitizer.sanitize(question, "moderator question")
                            .toDelimitedBlock(nonce));
        }
        prompt.append("\n\nExplain this to the moderator.");

        String request = "explain " + profile.playerName()
                + (question.isBlank() ? "" : ": " + question);
        ctx.replyMm("<gray>Thinking...</gray>");

        ChatRequest chat = ChatRequest.builder(cfg.backend().model())
                .system(SYSTEM_PROMPT)
                .user(prompt.toString())
                .temperature(cfg.backend().temperature())
                .maxOutputTokens(MAX_REPLY_TOKENS)
                .contextTokens(cfg.backend().contextTokens())
                .timeout(cfg.backend().requestTimeout())
                .build();

        long startNanos = System.nanoTime();
        workers.inference().execute(() -> connector.chat(chat).whenComplete((response, error) -> {
            Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);
            if (error != null) {
                audit(requestId, senderName, tier, request, "", AuditEvent.Outcome.ERROR,
                        String.valueOf(error), elapsed, -1);
                plugin.getLogger().log(Level.WARNING,
                        "Could not explain a behavioural profile", error);
                reply(sender, () -> sender.sendMessage(Text.prefixedMm(
                        "<red>The AI backend did not answer. Use /ai inspect "
                                + Text.escape(profile.playerName())
                                + " for the report without narration.</red>")));
                return;
            }

            String answer = response.content() == null ? "" : response.content().strip();
            if (answer.isEmpty()) {
                audit(requestId, senderName, tier, request, "", AuditEvent.Outcome.ERROR,
                        "the model returned nothing", elapsed, response.promptTokens());
                reply(sender, () -> sender.sendMessage(Text.prefixedMm(
                        "<red>The model returned an empty answer. Use /ai inspect "
                                + Text.escape(profile.playerName()) + " instead.</red>")));
                return;
            }

            audit(requestId, senderName, tier, request, answer, AuditEvent.Outcome.SUCCESS, "",
                    elapsed, response.promptTokens());
            reply(sender, () -> send(sender, profile, answer, response));
        }));
    }

    private static void send(CommandSender sender, AnomalyProfile profile, String answer,
                             ChatResponse response) {
        sender.sendMessage(Text.prefixedMm("<bold>" + Text.escape(profile.playerName())
                + "</bold> <dark_gray>- " + profile.confidencePercent()
                + " unusual for them</dark_gray>"));

        for (String line : answer.split("\n")) {
            if (!line.isBlank()) {
                sender.sendMessage(Text.plain("  " + line.strip()));
            }
        }

        if (response.wasTruncated()) {
            sender.sendMessage(Text.mm("  <dark_gray>(cut short by the output limit)</dark_gray>"));
        }
        sender.sendMessage(Text.mm("  <dark_gray>Narrated by the model. The measured report is "
                + "<white>/ai inspect " + Text.escape(profile.playerName())
                + " detail</white>.</dark_gray>"));
    }

    private void audit(String requestId, String senderName, String tier, String request,
                       String result, AuditEvent.Outcome outcome, String error, Duration elapsed,
                       int promptTokens) {
        audit.record(AuditEvent.builder(requestId, senderName)
                .tier(tier)
                .request(request)
                .reasoning("Narrated an existing behavioural profile. No tools were available to this call.")
                .result(result)
                .outcome(outcome)
                .error(error)
                .promptTokens(promptTokens)
                .countModelCall()
                .build(audit.now(), elapsed));
    }

    private void reply(CommandSender sender, Runnable work) {
        if (!plugin.isEnabled()) {
            return;
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!(sender instanceof Player player) || player.isOnline()) {
                    work.run();
                }
            });
        } catch (IllegalStateException | IllegalArgumentException ignored) {
        }
    }

    @Override
    public List<String> complete(CommandContext ctx) {
        return ctx.argCount() <= 1 ? AiCommand.visiblePlayerNames(ctx.sender()) : List.of();
    }
}

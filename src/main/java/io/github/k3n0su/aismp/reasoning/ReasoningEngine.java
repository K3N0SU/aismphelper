package io.github.k3n0su.aismp.reasoning;

import com.google.gson.JsonObject;
import io.github.k3n0su.aismp.ai.ChatRequest;
import io.github.k3n0su.aismp.ai.ChatResponse;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.ai.LocalModelConnector;
import io.github.k3n0su.aismp.ai.ModelException;
import io.github.k3n0su.aismp.ai.impl.TokenEstimator;
import io.github.k3n0su.aismp.audit.AuditEvent;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.context.ContextManager;
import io.github.k3n0su.aismp.execution.ActionExecutor;
import io.github.k3n0su.aismp.execution.MainThreadDispatcher;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.PromptSanitizer;
import io.github.k3n0su.aismp.security.SecurityManager;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolCatalogueRenderer;
import io.github.k3n0su.aismp.tool.ToolRegistry;
import org.bukkit.command.CommandSender;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ReasoningEngine {

    private final LocalModelConnector connector;
    private final ToolRegistry registry;
    private final ToolCatalogueRenderer renderer;
    private final ContextManager contextManager;
    private final ActionExecutor executor;
    private final SecurityManager security;
    private final MainThreadDispatcher dispatcher;
    private final Supplier<AiConfig> config;
    private final Logger logger;

    public ReasoningEngine(LocalModelConnector connector, ToolRegistry registry,
                           ToolCatalogueRenderer renderer, ContextManager contextManager,
                           ActionExecutor executor, SecurityManager security,
                           MainThreadDispatcher dispatcher, Supplier<AiConfig> config,
                           Logger logger) {
        this.connector = connector;
        this.registry = registry;
        this.renderer = renderer;
        this.contextManager = contextManager;
        this.executor = executor;
        this.security = security;
        this.dispatcher = dispatcher;
        this.config = config;
        this.logger = logger;
    }

    public CompletableFuture<ReasoningResult> handle(CommandSender requester, PermissionTier tier,
                                                     String request, String requestId,
                                                     List<String> memories) {
        long startNanos = System.nanoTime();
        AiConfig cfg = config.get();

        List<Tool> available;
        List<String> permittedNames;
        try {
            available = registry.availableFor(tier, security.policy());
            permittedNames = registry.availableNamesFor(tier, security.policy());
        } catch (IllegalStateException e) {
            return CompletableFuture.completedFuture(ReasoningResult.failed(
                    AuditEvent.Outcome.DENIED_PERMISSION,
                    "There are no AI tools available at your permission level.",
                    e.getMessage(), List.of(), 0, elapsed(startNanos)));
        }

        return dispatcher.submit(contextManager::current, Duration.ofSeconds(5))
                .exceptionally(error -> contextManager.cachedOnly())
                .thenCompose(context -> runLoop(requester, tier, request, requestId, memories,
                        available, permittedNames, context, cfg, startNanos));
    }

    private CompletableFuture<ReasoningResult> runLoop(
            CommandSender requester, PermissionTier tier, String request, String requestId,
            List<String> memories, List<Tool> available, List<String> permittedNames,
            String context, AiConfig cfg, long startNanos) {

        String nonce = PromptSanitizer.newNonce();
        String catalogue = renderer.render(available, request, cfg.reasoning().toolCatalogueTokens());
        String systemPrompt = PromptBuilder.buildSystemPrompt(
                cfg, tier, describeRequester(requester), catalogue, context, nonce, memories);

        JsonSchema schema = AgentTurn.schemaFor(permittedNames);

        List<io.github.k3n0su.aismp.ai.ChatMessage> messages = new ArrayList<>();
        messages.add(io.github.k3n0su.aismp.ai.ChatMessage.system(systemPrompt));
        messages.add(io.github.k3n0su.aismp.ai.ChatMessage.user(PromptBuilder.buildUserMessage(request)));

        LoopState state = new LoopState(messages, schema, cfg, startNanos,
                requester, tier, requestId);
        return step(state);
    }

    private CompletableFuture<ReasoningResult> step(LoopState state) {
        AiConfig cfg = state.config;

        if (state.elapsed().compareTo(cfg.reasoning().maxWallClock()) > 0) {
            return CompletableFuture.completedFuture(ReasoningResult.failed(
                    AuditEvent.Outcome.PARTIAL,
                    "I ran out of time on that request. " + describeProgress(state),
                    "wall clock exceeded " + cfg.reasoning().maxWallClock().toSeconds() + "s",
                    state.steps, state.modelCalls, state.elapsed()));
        }

        ChatRequest chatRequest = ChatRequest.builder(cfg.backend().model())
                .messages(state.messages)
                .schema(state.schema)
                .temperature(cfg.backend().temperature())
                .topP(cfg.backend().topP())
                .contextTokens(cfg.backend().contextTokens())
                .maxOutputTokens(cfg.backend().maxOutputTokens())
                .timeout(cfg.backend().requestTimeout())
                .keepAliveSeconds(cfg.backend().keepAliveSeconds())
                .build();

        state.modelCalls++;
        state.promptTokens += TokenEstimator.estimatePrompt(chatRequest);

        return connector.chat(chatRequest)
                .thenCompose(response -> onModelResponse(state, response))
                .exceptionallyCompose(error -> CompletableFuture.completedFuture(
                        onModelFailure(state, error)));
    }

    private CompletableFuture<ReasoningResult> onModelResponse(LoopState state, ChatResponse response) {
        Optional<JsonObject> parsed = JsonExtractor.extract(response.content());
        if (parsed.isEmpty()) {
            parsed = JsonRepair.repair(response.content());
        }

        if (parsed.isEmpty()) {
            String problem = response.wasTruncated() || JsonExtractor.looksTruncated(response.content())
                    ? "it was cut off before the JSON object was complete"
                    : "it was not valid JSON";
            return retryOrGiveUp(state, problem, response.content());
        }

        Optional<AgentTurn> turn = AgentTurn.parse(parsed.get());
        if (turn.isEmpty()) {
            return retryOrGiveUp(state,
                    "it did not say clearly whether you were calling a tool or answering",
                    response.content());
        }

        AgentTurn decision = turn.get();
        state.repairAttempts = 0;

        if (!decision.isToolCall()) {
            return CompletableFuture.completedFuture(ReasoningResult.answered(
                    decision.answer(), state.steps, state.modelCalls,
                    state.promptTokens, state.elapsed(), state.anyDenied));
        }

        if (state.steps.size() >= state.config.reasoning().maxSteps()) {
            state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.assistant(response.content()));
            state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.user(
                    "You have used all " + state.config.reasoning().maxSteps()
                            + " permitted tool calls. Reply now with action \"answer\", summarising "
                            + "what you did and what remains."));
            state.forceAnswer = true;
            return step(state);
        }

        return executor.execute(state.requester, state.tier, decision.tool(),
                        decision.parameters(), state.requestId)
                .thenCompose(result -> onToolResult(state, response, decision, result));
    }

    private CompletableFuture<ReasoningResult> onToolResult(LoopState state, ChatResponse response,
                                                            AgentTurn decision, ActionResult result) {
        if (result.status() == ActionResult.Status.DENIED) {
            state.anyDenied = true;
        }
        boolean stepSucceeded = switch (result.status()) {
            case SUCCESS, PARTIAL, NO_OP, NEEDS_CONFIRMATION -> true;
            case FAILED, DENIED -> false;
        };
        state.steps.add(new ReasoningResult.Step(
                decision.tool(),
                decision.parameters().toString(),
                decision.reasoning(),
                result.summary(),
                stepSucceeded));

        if (result.changedSomething()) {
            contextManager.invalidate();
        }

        if (result.status() == ActionResult.Status.NEEDS_CONFIRMATION) {
            return CompletableFuture.completedFuture(new ReasoningResult(
                    AuditEvent.Outcome.AWAITING_CONFIRMATION,
                    result.summary() + "\n" + result.detail(),
                    state.steps, state.modelCalls, state.promptTokens, state.elapsed(), null));
        }

        int remaining = state.config.reasoning().maxSteps() - state.steps.size();
        state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.assistant(response.content()));
        state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.user(
                PromptBuilder.buildObservationMessage(
                        result.toObservation(), result.detail(), remaining)));

        reassertRules(state);

        return step(state);
    }

    private void reassertRules(LoopState state) {
        List<String> rules = state.config.directives().rules();
        if (rules.isEmpty()) {
            return;
        }
        StringBuilder reminder = new StringBuilder("Operator rules still apply:\n");
        for (int i = 0; i < rules.size(); i++) {
            reminder.append(i + 1).append(". ").append(rules.get(i)).append('\n');
        }
        state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.system(reminder.toString().strip()));
    }

    private CompletableFuture<ReasoningResult> retryOrGiveUp(LoopState state, String problem,
                                                             String received) {
        if (state.repairAttempts >= state.config.reasoning().jsonRepairAttempts()) {
            return CompletableFuture.completedFuture(ReasoningResult.failed(
                    AuditEvent.Outcome.NO_PLAN,
                    "The AI could not produce a usable response. "
                            + "This usually means the model is too small for structured output; "
                            + "try a larger one, or check /ai status for the backend's capabilities.",
                    problem, state.steps, state.modelCalls, state.elapsed()));
        }
        state.repairAttempts++;
        state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.assistant(
                received == null ? "" : received));
        state.messages.add(io.github.k3n0su.aismp.ai.ChatMessage.user(
                PromptBuilder.buildRepairMessage(problem, received)));
        return step(state);
    }

    private ReasoningResult onModelFailure(LoopState state, Throwable error) {
        Throwable cause = unwrap(error);

        if (cause instanceof ModelException modelError) {
            AuditEvent.Outcome outcome = cause instanceof ModelException.RateLimited
                    ? AuditEvent.Outcome.RATE_LIMITED
                    : AuditEvent.Outcome.BACKEND_UNAVAILABLE;
            return ReasoningResult.failed(outcome, modelError.operatorMessage(),
                    modelError.getMessage(), state.steps, state.modelCalls, state.elapsed());
        }

        logger.log(Level.WARNING, "Reasoning failed unexpectedly", cause);
        return ReasoningResult.failed(AuditEvent.Outcome.ERROR,
                "Something went wrong while thinking about that. Check the server console.",
                String.valueOf(cause), state.steps, state.modelCalls, state.elapsed());
    }

    private static String describeProgress(LoopState state) {
        if (state.steps.isEmpty()) {
            return "Nothing was changed.";
        }
        List<String> done = new ArrayList<>();
        for (ReasoningResult.Step step : state.steps) {
            if (step.succeeded()) {
                done.add(step.tool());
            }
        }
        return done.isEmpty()
                ? "Nothing was successfully changed."
                : "Completed before running out of time: " + String.join(", ", done) + ".";
    }

    private static String describeRequester(CommandSender requester) {
        return requester instanceof org.bukkit.entity.Player player
                ? player.getName()
                : "the server console";
    }

    private static Duration elapsed(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof java.util.concurrent.CompletionException
                || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static final class LoopState {
        private final List<io.github.k3n0su.aismp.ai.ChatMessage> messages;
        private final JsonSchema schema;
        private final AiConfig config;
        private final long startNanos;
        private final CommandSender requester;
        private final PermissionTier tier;
        private final String requestId;
        private final List<ReasoningResult.Step> steps = new ArrayList<>();

        private int modelCalls;
        private int promptTokens;
        private int repairAttempts;
        private boolean forceAnswer;
        private boolean anyDenied;

        LoopState(List<io.github.k3n0su.aismp.ai.ChatMessage> messages, JsonSchema schema, AiConfig config,
                  long startNanos, CommandSender requester, PermissionTier tier, String requestId) {
            this.messages = messages;
            this.schema = schema;
            this.config = config;
            this.startNanos = startNanos;
            this.requester = requester;
            this.tier = tier;
            this.requestId = requestId;
        }

        Duration elapsed() {
            return Duration.ofNanos(System.nanoTime() - startNanos);
        }
    }
}

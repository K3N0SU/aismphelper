package io.github.k3n0su.aismp.audit;

import java.time.Duration;
import java.util.List;

public record AuditEvent(
        long timestampEpochMs,
        String requestId,
        Outcome outcome,
        String actor,
        String actorUuid,
        String tier,
        String request,
        String reasoning,
        List<String> commands,
        String result,
        String error,
        Duration duration,
        int modelCalls,
        int promptTokens
) {

    public AuditEvent {
        commands = List.copyOf(commands);
    }

    public enum Outcome {
        SUCCESS,
        PARTIAL,
        DENIED_PERMISSION,
        DENIED_POLICY,
        AWAITING_CONFIRMATION,
        RATE_LIMITED,
        BACKEND_UNAVAILABLE,
        NO_PLAN,
        ERROR;

        public boolean isNoteworthy() {
            return this != SUCCESS;
        }
    }

    public static Builder builder(String requestId, String actor) {
        return new Builder(requestId, actor);
    }

    public static final class Builder {
        private final String requestId;
        private final String actor;
        private String actorUuid;
        private String tier = "unknown";
        private String request = "";
        private String reasoning = "";
        private final List<String> commands = new java.util.ArrayList<>();
        private String result = "";
        private String error;
        private Outcome outcome = Outcome.ERROR;
        private int modelCalls;
        private int promptTokens = -1;

        private Builder(String requestId, String actor) {
            this.requestId = requestId;
            this.actor = actor;
        }

        public Builder actorUuid(String uuid) {
            this.actorUuid = uuid;
            return this;
        }

        public Builder tier(String tier) {
            this.tier = tier;
            return this;
        }

        public Builder request(String request) {
            this.request = request;
            return this;
        }

        public Builder reasoning(String reasoning) {
            this.reasoning = reasoning;
            return this;
        }

        public Builder command(String command) {
            this.commands.add(command);
            return this;
        }

        public Builder result(String result) {
            this.result = result;
            return this;
        }

        public Builder error(String error) {
            this.error = error;
            return this;
        }

        public Builder outcome(Outcome outcome) {
            this.outcome = outcome;
            return this;
        }

        public Builder countModelCall() {
            this.modelCalls++;
            return this;
        }

        public Builder promptTokens(int tokens) {
            this.promptTokens = tokens;
            return this;
        }

        public AuditEvent build(long nowEpochMs, Duration duration) {
            return new AuditEvent(nowEpochMs, requestId, outcome, actor, actorUuid, tier,
                    request, reasoning, commands, result, error, duration, modelCalls, promptTokens);
        }
    }
}

package io.github.k3n0su.aismp.reasoning;

import io.github.k3n0su.aismp.audit.AuditEvent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public record ReasoningResult(
        AuditEvent.Outcome outcome,
        String reply,
        List<Step> steps,
        int modelCalls,
        int promptTokens,
        Duration duration,
        String error
) {

    public ReasoningResult {
        steps = List.copyOf(steps);
        reply = reply == null ? "" : reply;
    }

    public record Step(String tool, String parameters, String reasoning, String observation,
                       boolean succeeded) {
    }

    public boolean isSuccess() {
        return outcome == AuditEvent.Outcome.SUCCESS || outcome == AuditEvent.Outcome.PARTIAL;
    }

    public String reasoningSummary() {
        if (steps.isEmpty()) {
            return "answered directly without using tools";
        }
        List<String> parts = new ArrayList<>(steps.size());
        for (Step step : steps) {
            parts.add(step.tool() + (step.succeeded() ? "" : " (failed)"));
        }
        return String.join(" then ", parts);
    }

    public List<String> executedCommands() {
        List<String> out = new ArrayList<>(steps.size());
        for (Step step : steps) {
            out.add(step.tool() + " " + step.parameters());
        }
        return out;
    }

    public static ReasoningResult answered(String reply, List<Step> steps, int modelCalls,
                                           int promptTokens, Duration duration, boolean denied) {
        boolean anyFailed = steps.stream().anyMatch(step -> !step.succeeded());
        boolean nothingSucceeded = steps.stream().noneMatch(Step::succeeded);

        AuditEvent.Outcome outcome;
        if (denied && nothingSucceeded) {
            outcome = AuditEvent.Outcome.DENIED_POLICY;
        } else if (anyFailed) {
            outcome = AuditEvent.Outcome.PARTIAL;
        } else {
            outcome = AuditEvent.Outcome.SUCCESS;
        }
        return new ReasoningResult(outcome, reply, steps, modelCalls, promptTokens, duration, null);
    }

    public static ReasoningResult failed(AuditEvent.Outcome outcome, String reply, String error,
                                         List<Step> steps, int modelCalls, Duration duration) {
        return new ReasoningResult(outcome, reply, steps, modelCalls, -1, duration, error);
    }
}

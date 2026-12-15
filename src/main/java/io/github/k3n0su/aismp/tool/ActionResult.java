package io.github.k3n0su.aismp.tool;

import java.util.List;

public record ActionResult(
        Status status,
        String summary,
        String detail,
        List<String> affectedPlayers,
        List<String> affectedWorlds,
        String undoHint
) {

    public enum Status {
        SUCCESS,
        PARTIAL,
        NO_OP,
        FAILED,
        DENIED,
        NEEDS_CONFIRMATION
    }

    public ActionResult {
        summary = summary == null ? "" : summary;
        affectedPlayers = List.copyOf(affectedPlayers);
        affectedWorlds = List.copyOf(affectedWorlds);
    }

    public boolean changedSomething() {
        return status == Status.SUCCESS || status == Status.PARTIAL;
    }

    public boolean isTerminal() {
        return status != Status.NEEDS_CONFIRMATION;
    }

    public static ActionResult success(String summary) {
        return new ActionResult(Status.SUCCESS, summary, null, List.of(), List.of(), null);
    }

    public static ActionResult successUndoable(String summary, String undoHint) {
        return new ActionResult(Status.SUCCESS, summary, null, List.of(), List.of(), undoHint);
    }

    public static ActionResult successForPlayers(String summary, List<String> players) {
        return new ActionResult(Status.SUCCESS, summary, null, players, List.of(), null);
    }

    public static ActionResult successForWorld(String summary, String world) {
        return new ActionResult(Status.SUCCESS, summary, null, List.of(), List.of(world), null);
    }

    public static ActionResult report(String summary, String detail) {
        return new ActionResult(Status.SUCCESS, summary, detail, List.of(), List.of(), null);
    }

    public static ActionResult noOp(String summary) {
        return new ActionResult(Status.NO_OP, summary, null, List.of(), List.of(), null);
    }

    public static ActionResult failed(String summary) {
        return new ActionResult(Status.FAILED, summary, null, List.of(), List.of(), null);
    }

    public static ActionResult denied(String reason) {
        return new ActionResult(Status.DENIED, reason, null, List.of(), List.of(), null);
    }

    public static ActionResult partial(String summary, List<String> affected) {
        return new ActionResult(Status.PARTIAL, summary, null, affected, List.of(), null);
    }

    public static ActionResult needsConfirmation(String summary, String token) {
        return new ActionResult(Status.NEEDS_CONFIRMATION, summary,
                "Confirm with: /ai confirm " + token, List.of(), List.of(), null);
    }

    public String toObservation() {
        return switch (status) {
            case SUCCESS -> "OK: " + summary;
            case PARTIAL -> "PARTIAL: " + summary + " Do not repeat the part that already succeeded.";
            case NO_OP -> "ALREADY DONE: " + summary;
            case FAILED -> "FAILED: " + summary;
            case DENIED -> "DENIED: " + summary;
            case NEEDS_CONFIRMATION -> "AWAITING CONFIRMATION: " + summary
                    + " Tell the staff member how to confirm; do not attempt it again yourself.";
        };
    }
}

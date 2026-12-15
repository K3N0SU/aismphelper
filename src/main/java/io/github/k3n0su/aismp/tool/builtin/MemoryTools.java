package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.memory.MemoryManager;
import io.github.k3n0su.aismp.memory.MemoryRecord;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;

import java.util.List;

public final class MemoryTools {

    private MemoryTools() {
    }

    public static List<Tool> all(MemoryManager memory) {
        return List.of(
                memoryRemember(memory),
                memoryRecall(memory),
                memoryForget(memory));
    }

    public static Tool memoryRemember(MemoryManager memory) {
        return SimpleTool.named("memory_remember", RiskLevel.PLUGIN_DATA)
                .describe("Store something for future sessions: a note about a player, an operator "
                        + "preference, a fact about this server, or the outcome of an investigation. "
                        + "Use this whenever a staff member tells you something worth keeping.")
                .keywords("remember", "note", "record", "store", "memorise", "memorize", "keep",
                        "preference", "always", "never")
                .offMainThread()
                .schema(JsonSchema.object("memory_remember")
                        .enumProperty("kind", "What sort of memory this is.",
                                List.of("player_note", "preference", "server_fact", "decision",
                                        "investigation"), true)
                        .stringProperty("subject",
                                "Who or what it is about. A player name for a player note; omit for a "
                                        + "general fact.", false)
                        .stringProperty("content",
                                "The memory itself, as one clear sentence you will understand later.", true)
                        .build())
                .examples("{\"kind\":\"player_note\",\"subject\":\"Steve\","
                                + "\"content\":\"Warned for building too close to spawn.\"}",
                        "{\"kind\":\"preference\",\"content\":\"Announce restarts twice, "
                                + "ten minutes and one minute before.\"}")
                .body(context -> {
                    if (!context.config().memory().enabled()) {
                        return ActionResult.failed("Long-term memory is disabled in the configuration, "
                                + "so I cannot store anything. Set memory.enabled to true.");
                    }
                    MemoryRecord.Kind kind = MemoryRecord.Kind.parse(
                            context.params().requireString("kind"));
                    String subject = context.params().string("subject", "");
                    String content = context.params().requireString("content");

                    String id = memory.remember(kind, subject, content,
                            context.requester().getName());

                    if (memory.isReadOnly()) {
                        return ActionResult.partial("Noted for this session, but memory.json could not be "
                                + "read at startup so it will not persist. Check the server console.",
                                List.of());
                    }
                    return ActionResult.successUndoable(
                            "Remembered: " + content,
                            "memory_forget with the id " + id);
                })
                .build();
    }

    public static Tool memoryRecall(MemoryManager memory) {
        return SimpleTool.named("memory_recall", RiskLevel.READ_ONLY)
                .describe("Look up what you remember about a player or topic. Relevant memories are "
                        + "already included automatically, so use this only to search for something "
                        + "specific.")
                .keywords("recall", "remember", "memory", "notes", "history", "previous", "before",
                        "last", "past")
                .offMainThread()
                .schema(JsonSchema.object("memory_recall")
                        .stringProperty("about",
                                "A player name or topic to search your memory for.", true)
                        .build())
                .body(context -> {
                    String about = context.params().requireString("about");

                    List<MemoryRecord> direct = memory.about(about);
                    if (!direct.isEmpty()) {
                        StringBuilder detail = new StringBuilder();
                        for (MemoryRecord record : direct) {
                            detail.append("- ").append(record.toPromptLine()).append('\n');
                        }
                        return ActionResult.report(
                                "Found " + direct.size() + " memory(ies) about " + about + ".",
                                detail.toString());
                    }

                    List<String> relevant = memory.recall(about);
                    if (relevant.isEmpty()) {
                        return ActionResult.report("I have nothing stored about " + about + ".",
                                "No matching memories.");
                    }
                    return ActionResult.report(
                            "Found " + relevant.size() + " related memory(ies).",
                            String.join("\n", relevant.stream().map(line -> "- " + line).toList()));
                })
                .build();
    }

    public static Tool memoryForget(MemoryManager memory) {
        return SimpleTool.named("memory_forget", RiskLevel.PLUGIN_DATA)
                .describe("Delete what you remember about a player or topic. Use this when a note is "
                        + "wrong or no longer relevant.")
                .keywords("forget", "delete", "remove", "clear", "erase", "wrong", "outdated")
                .offMainThread()
                .schema(JsonSchema.object("memory_forget")
                        .stringProperty("subject",
                                "The player name or topic whose memories should be deleted.", true)
                        .build())
                .body(context -> {
                    String subject = context.params().requireString("subject");
                    int removed = memory.forget(subject);

                    if (removed == 0) {
                        return ActionResult.noOp("I had nothing stored about " + subject + ".");
                    }
                    return ActionResult.success("Forgot " + removed + " memory(ies) about "
                            + subject + ". That cannot be undone.");
                })
                .build();
    }
}

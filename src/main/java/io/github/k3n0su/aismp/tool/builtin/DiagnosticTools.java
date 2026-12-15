package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.audit.Redactor;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.diagnostic.LogTail;
import io.github.k3n0su.aismp.diagnostic.PluginConflictAnalyzer;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public final class DiagnosticTools {

    private static final int DEFAULT_LINES = 25;

    private DiagnosticTools() {
    }

    public static List<Tool> all(Supplier<AiConfig> config) {
        return List.of(
                logErrors(config),
                logTail(config),
                pluginDiagnosis());
    }

    public static Tool logErrors(Supplier<AiConfig> config) {
        return SimpleTool.named("log_errors", RiskLevel.READ_ONLY)
                .describe("Read recent errors, warnings and stack traces from the server log, with a "
                        + "guess at which plugin each came from. Use this whenever asked why something "
                        + "is broken, failing, or throwing errors.")
                .keywords("error", "errors", "exception", "stacktrace", "stack trace", "broken",
                        "failing", "why", "log", "logs", "warning", "warnings", "crash", "console",
                        "what went wrong", "problem")
                .tier(PermissionTier.ADMIN)
                .schema(JsonSchema.object("log_errors")
                        .integerProperty("lines",
                                "How many matching lines to return. Defaults to 25.", 1,
                                LogTail.MAX_LINES, false)
                        .build())
                .examples("{}", "{\"lines\":40}")
                .body(context -> {
                    Path log = serverLog();
                    Redactor redactor = new Redactor(config.get().logging().redactIps());
                    int lines = context.params().intInRange("lines", DEFAULT_LINES, 1,
                            LogTail.MAX_LINES);

                    List<String> problems = LogTail.problems(log, lines);
                    if (problems.isEmpty()) {
                        return ActionResult.report(
                                "No errors or warnings in the recent log.",
                                "Scanned the last " + LogTail.MAX_LINES + " lines of "
                                        + log.getFileName() + " and found nothing matching an error or "
                                        + "warning. Anything older than that is not covered, so this is "
                                        + "not proof the server has been healthy all day.");
                    }

                    List<String> pluginNames = enabledPluginNames();
                    Map<String, Integer> byPlugin = new HashMap<>();
                    StringBuilder detail = new StringBuilder();
                    int severe = 0;

                    for (String line : problems) {
                        String redacted = redact(redactor, line);
                        String plugin = LogTail.attributeToPlugin(line, pluginNames);
                        if (!plugin.isEmpty()) {
                            byPlugin.merge(plugin, 1, Integer::sum);
                        }
                        if (LogTail.isSevere(line)) {
                            severe++;
                        }
                        detail.append(redacted).append('\n');
                    }

                    if (!byPlugin.isEmpty()) {
                        detail.append("\nLikely sources (a guess from logger tags and stack frames, not "
                                + "a fact):\n");
                        byPlugin.entrySet().stream()
                                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                                .forEach(entry -> detail.append("- ").append(entry.getKey())
                                        .append(": ").append(entry.getValue())
                                        .append(" line(s)\n"));
                    }

                    return ActionResult.report(
                            problems.size() + " problem line(s) in the recent log, " + severe
                                    + " of them errors rather than warnings.",
                            detail.toString());
                })
                .offMainThread()
                .build();
    }

    public static Tool logTail(Supplier<AiConfig> config) {
        return SimpleTool.named("log_tail", RiskLevel.READ_ONLY)
                .describe("Read the last lines of the server log verbatim, including normal activity. "
                        + "Use this when the errors alone do not explain something and you need to see "
                        + "what happened around them.")
                .keywords("log", "logs", "latest.log", "console", "tail", "recent", "what happened",
                        "history", "output")
                .tier(PermissionTier.ADMIN)
                .schema(JsonSchema.object("log_tail")
                        .integerProperty("lines", "How many lines to return. Defaults to 25.", 1,
                                LogTail.MAX_LINES, false)
                        .build())
                .examples("{}", "{\"lines\":50}")
                .body(context -> {
                    Path log = serverLog();
                    Redactor redactor = new Redactor(config.get().logging().redactIps());
                    int lines = context.params().intInRange("lines", DEFAULT_LINES, 1,
                            LogTail.MAX_LINES);

                    List<String> tail = LogTail.tail(log, lines);
                    if (tail.isEmpty()) {
                        return ActionResult.failed("Could not read " + log
                                + ". The file may not exist, or the server may not have permission to "
                                + "read it. This is not a sign of a problem with the server itself.");
                    }

                    StringBuilder detail = new StringBuilder();
                    for (String line : tail) {
                        detail.append(redact(redactor, line)).append('\n');
                    }
                    return ActionResult.report(
                            "The last " + tail.size() + " line(s) of " + log.getFileName() + ".",
                            detail.toString());
                })
                .offMainThread()
                .build();
    }

    public static Tool pluginDiagnosis() {
        return SimpleTool.named("plugin_diagnosis", RiskLevel.READ_ONLY)
                .describe("Check for plugins that failed to enable, missing dependencies, and pairs of "
                        + "plugins that both try to own the same job. Use this when asked whether any "
                        + "plugins are conflicting or broken.")
                .keywords("conflict", "conflicts", "conflicting", "plugin", "plugins", "broken",
                        "not working", "failed to load", "dependency", "dependencies", "incompatible",
                        "clash", "duplicate")
                .tier(PermissionTier.ADMIN)
                .body(context -> {
                    List<PluginConflictAnalyzer.Finding> findings = PluginConflictAnalyzer.analyse();
                    if (findings.isEmpty()) {
                        return ActionResult.report("Nothing stood out about the installed plugins.",
                                PluginConflictAnalyzer.summarise()
                                        + ". Every plugin is enabled, no dependency is missing, and no "
                                        + "two of them are known to compete for the same job. Note that "
                                        + "this only checks a specific list of known overlaps; it cannot "
                                        + "detect a conflict in general.");
                    }

                    StringBuilder detail = new StringBuilder();
                    detail.append(PluginConflictAnalyzer.summarise()).append("\n\n");

                    int problems = 0;
                    for (PluginConflictAnalyzer.Finding finding : findings) {
                        boolean isProblem = finding.severity()
                                == PluginConflictAnalyzer.Finding.Severity.PROBLEM;
                        if (isProblem) {
                            problems++;
                        }
                        detail.append(isProblem ? "[PROBLEM] " : "[WORTH CHECKING] ")
                                .append(finding.subject()).append(' ')
                                .append(finding.description()).append('\n');
                    }
                    detail.append("\nOnly the PROBLEM lines are definitely wrong. The others are "
                            + "commonly intentional, so do not report them as faults.");

                    return ActionResult.report(
                            problems > 0
                                    ? problems + " plugin problem(s) and "
                                    + (findings.size() - problems) + " thing(s) worth checking."
                                    : findings.size() + " thing(s) worth checking, none of them "
                                    + "definitely wrong.",
                            detail.toString());
                })
                .build();
    }

    private static Path serverLog() {
        return Bukkit.getWorldContainer().toPath().resolve("logs").resolve("latest.log");
    }

    private static String redact(Redactor redactor, String line) {
        return redactor.scrub(line);
    }

    private static List<String> enabledPluginNames() {
        List<String> names = new ArrayList<>();
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            names.add(plugin.getName());
        }
        return names;
    }
}

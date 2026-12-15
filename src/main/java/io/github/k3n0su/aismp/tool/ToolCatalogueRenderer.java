package io.github.k3n0su.aismp.tool;

import io.github.k3n0su.aismp.ai.impl.TokenEstimator;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class ToolCatalogueRenderer {

    private static final int DETAILED_LIMIT = 6;

    private final ToolRelevanceScorer scorer;

    public ToolCatalogueRenderer() {
        this(new ToolRelevanceScorer());
    }

    public ToolCatalogueRenderer(ToolRelevanceScorer scorer) {
        this.scorer = scorer;
    }

    public String render(List<Tool> available, String request, int tokenBudget) {
        if (available.isEmpty()) {
            return "No tools are available to you.";
        }

        List<Tool> ranked = scorer.rank(available, request);
        StringBuilder out = new StringBuilder(1024);
        out.append("AVAILABLE TOOLS\n");

        Set<String> detailed = new LinkedHashSet<>();
        int detailedCount = Math.min(DETAILED_LIMIT, ranked.size());
        if (detailedCount > 0) {
            out.append("Most relevant to this request:\n");
            for (int i = 0; i < detailedCount; i++) {
                Tool tool = ranked.get(i);
                detailed.add(tool.name());
                appendDetailed(out, tool);
            }
        }

        List<Tool> remaining = new ArrayList<>();
        for (Tool tool : ranked) {
            if (!detailed.contains(tool.name())) {
                remaining.add(tool);
            }
        }

        if (!remaining.isEmpty()) {
            out.append("\nAlso available (call tool_describe for parameters):\n");
            int used = TokenEstimator.estimate(out.toString());
            int omitted = 0;

            for (Tool tool : remaining) {
                String line = "- " + tool.name() + ": " + tool.description() + "\n";
                int lineTokens = TokenEstimator.estimate(line);
                if (used + lineTokens > tokenBudget - 30) {
                    omitted++;
                    continue;
                }
                out.append(line);
                used += lineTokens;
            }

            if (omitted > 0) {
                out.append("- ...and ").append(omitted)
                        .append(" more tools not listed here. Call tool_search with a keyword to find them.\n");
            }
        }

        return out.toString();
    }

    private static void appendDetailed(StringBuilder out, Tool tool) {
        out.append("- ").append(tool.name()).append(": ").append(tool.description());
        if (tool.risk().requiresConfirmation()) {
            out.append(" (").append(tool.risk().label())
                    .append(" - will require operator confirmation)");
        }
        out.append('\n');

        var schema = tool.parameterSchema();
        if (schema == null) {
            out.append("    parameters: none\n");
        } else {
            out.append("    parameters: ").append(compactSchema(schema.json())).append('\n');
        }
        for (String example : tool.examples()) {
            out.append("    example: ").append(example).append('\n');
        }
    }

    static String compactSchema(String schemaJson) {
        try {
            var root = com.google.gson.JsonParser.parseString(schemaJson).getAsJsonObject();
            var properties = root.getAsJsonObject("properties");
            if (properties == null || properties.isEmpty()) {
                return "none";
            }
            Set<String> required = new LinkedHashSet<>();
            var requiredArray = root.getAsJsonArray("required");
            if (requiredArray != null) {
                requiredArray.forEach(element -> required.add(element.getAsString()));
            }

            List<String> parts = new ArrayList<>();
            for (var entry : properties.entrySet()) {
                var property = entry.getValue().getAsJsonObject();
                StringBuilder part = new StringBuilder(entry.getKey());

                var enumValues = property.getAsJsonArray("enum");
                if (enumValues != null) {
                    List<String> options = new ArrayList<>();
                    enumValues.forEach(value -> options.add(value.getAsString()));
                    part.append('=').append(String.join("|", options));
                } else {
                    String type = property.has("type") ? property.get("type").getAsString() : "string";
                    part.append(':').append(type);
                }
                if (!required.contains(entry.getKey())) {
                    part.append('?');
                }
                parts.add(part.toString());
            }
            return String.join(", ", parts);
        } catch (RuntimeException e) {
            return "(schema unavailable)";
        }
    }

    public String describe(List<Tool> available, List<String> names) {
        StringBuilder out = new StringBuilder(512);
        for (String name : names) {
            Tool found = available.stream()
                    .filter(tool -> tool.name().equalsIgnoreCase(name))
                    .findFirst()
                    .orElse(null);
            if (found == null) {
                out.append("- ").append(name)
                        .append(": no such tool, or you do not have permission to use it\n");
                continue;
            }
            appendDetailed(out, found);
        }
        return out.toString();
    }

    public String search(List<Tool> available, String keyword, int limit) {
        String needle = keyword == null ? "" : keyword.toLowerCase(Locale.ROOT).strip();
        if (needle.isEmpty()) {
            return "Provide a keyword to search for.";
        }
        List<Tool> matches = new ArrayList<>();
        for (Tool tool : available) {
            if (tool.name().contains(needle)
                    || tool.description().toLowerCase(Locale.ROOT).contains(needle)
                    || tool.keywords().stream()
                    .anyMatch(word -> word.toLowerCase(Locale.ROOT).contains(needle))) {
                matches.add(tool);
                if (matches.size() >= limit) {
                    break;
                }
            }
        }
        if (matches.isEmpty()) {
            return "No tools match '" + keyword + "'.";
        }
        StringBuilder out = new StringBuilder();
        for (Tool tool : matches) {
            appendDetailed(out, tool);
        }
        return out.toString();
    }
}

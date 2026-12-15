package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolCatalogueRenderer;
import io.github.k3n0su.aismp.tool.ToolContext;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.tool.ToolRegistry;

import java.util.List;

public final class MetaTools {

    private MetaTools() {
    }

    public static List<Tool> all(ToolRegistry registry, ToolCatalogueRenderer renderer) {
        return List.of(
                toolSearch(registry, renderer),
                toolDescribe(registry, renderer));
    }

    public static Tool toolSearch(ToolRegistry registry, ToolCatalogueRenderer renderer) {
        return new Tool() {
            @Override
            public String name() {
                return "tool_search";
            }

            @Override
            public String description() {
                return "Search all your available tools by keyword. Use this when the tool you need is "
                        + "not in the detailed list above, before concluding you cannot do something.";
            }

            @Override
            public RiskLevel risk() {
                return RiskLevel.READ_ONLY;
            }

            @Override
            public boolean requiresMainThread() {
                return false;
            }

            @Override
            public JsonSchema parameterSchema() {
                return JsonSchema.object("tool_search")
                        .stringProperty("keyword",
                                "A single word describing what you want to do, e.g. 'teleport', "
                                        + "'weather', 'ban'.", true)
                        .build();
            }

            @Override
            public List<String> keywords() {
                return List.of("tool", "tools", "search", "find", "capability", "can");
            }

            @Override
            public List<String> examples() {
                return List.of("{\"keyword\":\"teleport\"}");
            }

            @Override
            public ActionResult execute(ToolContext context) throws ToolException {
                String keyword = context.params().requireString("keyword");
                List<Tool> available = registry.availableFor(
                        context.tier(), context.security().policy());
                String result = renderer.search(available, keyword, 12);
                return ActionResult.report("Searched tools for '" + keyword + "'.", result);
            }
        };
    }

    public static Tool toolDescribe(ToolRegistry registry, ToolCatalogueRenderer renderer) {
        return new Tool() {
            @Override
            public String name() {
                return "tool_describe";
            }

            @Override
            public String description() {
                return "Get the exact parameters for one or more tools by name. Use this before calling "
                        + "a tool whose parameters were not shown in full.";
            }

            @Override
            public RiskLevel risk() {
                return RiskLevel.READ_ONLY;
            }

            @Override
            public boolean requiresMainThread() {
                return false;
            }

            @Override
            public JsonSchema parameterSchema() {
                return JsonSchema.object("tool_describe")
                        .stringArrayProperty("tools", "Exact tool names to describe.", true)
                        .build();
            }

            @Override
            public List<String> keywords() {
                return List.of("tool", "describe", "parameters", "arguments", "how", "usage");
            }

            @Override
            public List<String> examples() {
                return List.of("{\"tools\":[\"player_teleport\",\"world_time\"]}");
            }

            @Override
            public ActionResult execute(ToolContext context) throws ToolException {
                List<String> names = context.params().stringList("tools");
                if (names.isEmpty()) {
                    throw ToolException.missingParameter("tools", "a list of tool names");
                }
                List<Tool> available = registry.availableFor(
                        context.tier(), context.security().policy());
                String result = renderer.describe(available, names);
                return ActionResult.report("Described " + names.size() + " tool(s).", result);
            }
        };
    }
}

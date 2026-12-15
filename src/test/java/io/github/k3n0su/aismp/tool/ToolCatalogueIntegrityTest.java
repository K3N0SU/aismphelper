package io.github.k3n0su.aismp.tool;

import io.github.k3n0su.aismp.tool.builtin.AlertTools;
import io.github.k3n0su.aismp.tool.builtin.BehaviorTools;
import io.github.k3n0su.aismp.tool.builtin.DiagnosticTools;
import io.github.k3n0su.aismp.tool.builtin.InfoTools;
import io.github.k3n0su.aismp.tool.builtin.IntegrationTools;
import io.github.k3n0su.aismp.tool.builtin.MemoryTools;
import io.github.k3n0su.aismp.tool.builtin.ModerationTools;
import io.github.k3n0su.aismp.tool.builtin.PlayerTools;
import io.github.k3n0su.aismp.tool.builtin.ServerTools;
import io.github.k3n0su.aismp.tool.builtin.WorldLifecycleTools;
import io.github.k3n0su.aismp.tool.builtin.WorldTools;
import io.github.k3n0su.aismp.config.ConfigLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolCatalogueIntegrityTest {

    private static Map<String, List<Tool>> allGroups() {
        Map<String, List<Tool>> groups = new LinkedHashMap<>();
        groups.put("InfoTools", InfoTools.all());
        groups.put("WorldTools", WorldTools.all());
        groups.put("WorldLifecycleTools", WorldLifecycleTools.all(null));
        groups.put("PlayerTools", PlayerTools.all());
        groups.put("ModerationTools", ModerationTools.all());
        groups.put("ServerTools", ServerTools.all(null));
        groups.put("MemoryTools", MemoryTools.all(null));
        groups.put("BehaviorTools", BehaviorTools.all(null, ConfigLoader::defaults));
        groups.put("AlertTools", AlertTools.all(null));
        groups.put("IntegrationTools", IntegrationTools.all(null, null));
        groups.put("DiagnosticTools", DiagnosticTools.all(ConfigLoader::defaults));
        return groups;
    }

    @Test
    @DisplayName("no two builtin tools share a name")
    void namesAreUnique() {
        Map<String, String> owners = new LinkedHashMap<>();
        List<String> collisions = new ArrayList<>();

        allGroups().forEach((group, tools) -> {
            for (Tool tool : tools) {
                String previous = owners.putIfAbsent(tool.name(), group);
                if (previous != null) {
                    collisions.add(tool.name() + " is declared in both " + previous + " and " + group);
                }
            }
        });

        assertTrue(collisions.isEmpty(),
                "duplicate tool names would stop the plugin enabling at all: " + collisions);
    }

    @Test
    @DisplayName("every tool has a name the model can emit in a schema enum")
    void namesAreWellFormed() {
        for (Tool tool : everyTool()) {
            String name = tool.name();
            assertTrue(name.matches("[a-z][a-z0-9_]{2,39}"),
                    "'" + name + "' must be lower_snake_case, 3 to 40 characters");
            assertFalse(name.endsWith("_"), "'" + name + "' should not end with an underscore");
        }
    }

    @Test
    @DisplayName("every tool describes itself well enough for a model to choose it")
    void descriptionsAreUsable() {
        for (Tool tool : everyTool()) {
            String description = tool.description();
            assertTrue(description.length() >= 40,
                    tool.name() + " has a description too short to select on: '" + description + "'");
            assertTrue(description.endsWith(".") || description.endsWith("\"") || description.endsWith("'"),
                    tool.name() + " description should be a complete sentence: '" + description + "'");
        }
    }

    @Test
    @DisplayName("every mutating tool declares a tier above moderator")
    void mutatingToolsAreGated() {
        List<String> underGated = new ArrayList<>();
        for (Tool tool : everyTool()) {
            RiskLevel risk = tool.risk();
            if (risk.mutates() && tool.requiredTier().ordinal()
                    < risk.minimumTier().ordinal()) {
                underGated.add(tool.name() + " is " + risk + " but only requires "
                        + tool.requiredTier());
            }
        }
        assertTrue(underGated.isEmpty(), "tools gated below their risk level: " + underGated);
    }

    @Test
    @DisplayName("every tool carries keywords, since relevance ranking is how the model finds it")
    void keywordsArePresent() {
        List<String> bare = new ArrayList<>();
        for (Tool tool : everyTool()) {
            if (tool.keywords().isEmpty()) {
                bare.add(tool.name());
            }
        }
        assertTrue(bare.isEmpty(), "tools with no keywords cannot be found by relevance: " + bare);
    }

    @Test
    @DisplayName("the destructive tools are exactly the ones expected to be")
    void destructiveToolsAreKnown() {
        Set<String> expected = new TreeSet<>(Set.of("world_delete", "server_shutdown"));
        Set<String> actual = new TreeSet<>();
        for (Tool tool : everyTool()) {
            if (tool.risk() == RiskLevel.DESTRUCTIVE) {
                actual.add(tool.name());
            }
        }
        org.junit.jupiter.api.Assertions.assertEquals(expected, actual,
                "the set of irreversible tools changed. If that was deliberate, update this test; "
                        + "if not, the new tool is asking for far more trust than it should.");
    }

    @Test
    @DisplayName("tool names do not collide case-insensitively either")
    void namesAreUniqueIgnoringCase() {
        Map<String, String> seen = new LinkedHashMap<>();
        List<String> collisions = new ArrayList<>();
        for (Tool tool : everyTool()) {
            String previous = seen.putIfAbsent(tool.name().toLowerCase(Locale.ROOT), tool.name());
            if (previous != null) {
                collisions.add(previous + " and " + tool.name());
            }
        }
        assertTrue(collisions.isEmpty(), "case-insensitive name collisions: " + collisions);
    }

    private static List<Tool> everyTool() {
        List<Tool> all = new ArrayList<>();
        allGroups().values().forEach(all::addAll);
        assertFalse(all.isEmpty(), "no tools were collected, so this test is checking nothing");
        return all;
    }
}

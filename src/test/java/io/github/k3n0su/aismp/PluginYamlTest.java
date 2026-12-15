package io.github.k3n0su.aismp;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginYamlTest {

    private static YamlConfiguration load() {
        InputStream in = PluginYamlTest.class.getClassLoader().getResourceAsStream("plugin.yml");
        assertNotNull(in, "plugin.yml is missing from the jar resources");
        try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(reader);
            return yaml;
        } catch (Exception e) {
            throw new AssertionError("plugin.yml is not valid YAML: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> rawPermissions() {
        Object loaded = new org.yaml.snakeyaml.Yaml().load(rawText());
        assertTrue(loaded instanceof Map, "plugin.yml root is not a mapping");
        Object permissions = ((Map<String, Object>) loaded).get("permissions");
        assertNotNull(permissions, "plugin.yml has no permissions section");
        assertTrue(permissions instanceof Map, "permissions is not a mapping");
        return (Map<String, Object>) permissions;
    }

    private static String rawText() {
        try (InputStream in = PluginYamlTest.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            assertNotNull(in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("could not read plugin.yml", e);
        }
    }

    @Test
    @DisplayName("plugin.yml parses as YAML")
    void parses() {
        YamlConfiguration yaml = load();
        assertEquals("AiSMPHelper", yaml.getString("name"));
        assertEquals("io.github.k3n0su.aismp.AiSmpHelperPlugin", yaml.getString("main"));
        assertEquals("1.21", yaml.getString("api-version"));
    }

    @Test
    @DisplayName("the declared main class exists and extends JavaPlugin")
    void mainClassExists() throws Exception {
        String main = load().getString("main");
        assertNotNull(main);
        Class<?> type = Class.forName(main);
        assertTrue(org.bukkit.plugin.java.JavaPlugin.class.isAssignableFrom(type),
                main + " must extend JavaPlugin");
    }

    @Test
    @DisplayName("no description value contains an unquoted colon")
    void noUnquotedColonsInDescriptions() {
        List<String> offenders = new ArrayList<>();
        String[] lines = rawText().split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.startsWith("description:")) {
                continue;
            }
            String value = line.substring("description:".length()).trim();
            if (value.isEmpty() || value.startsWith("'") || value.startsWith("\"")
                    || value.startsWith("|") || value.startsWith(">")) {
                continue;
            }
            if (value.contains(": ")) {
                offenders.add("line " + (i + 1) + ": " + line);
            }
        }
        assertTrue(offenders.isEmpty(),
                "unquoted colon in a description makes plugin.yml unparseable:\n"
                        + String.join("\n", offenders));
    }

    @Test
    @DisplayName("plugin.yml contains no tab characters")
    void noTabs() {
        String text = rawText();
        int tab = text.indexOf('\t');
        if (tab >= 0) {
            long line = text.substring(0, tab).chars().filter(c -> c == '\n').count() + 1;
            throw new AssertionError("plugin.yml contains a tab on line " + line);
        }
    }

    @Test
    @DisplayName("the ai command is declared with its permission")
    void commandDeclared() {
        YamlConfiguration yaml = load();
        var commands = yaml.getConfigurationSection("commands");
        assertNotNull(commands, "no commands section");
        assertTrue(commands.contains("ai"), "the 'ai' command must be declared");
        assertEquals("aismp.use", commands.getString("ai.permission"));
    }

    @Test
    @DisplayName("every permission node used in code is declared")
    void allCodePermissionsDeclared() {
        Set<String> declared = rawPermissions().keySet();

        List<String> required = List.of(
                "aismp.owner", "aismp.admin", "aismp.mod", "aismp.use",
                "aismp.status", "aismp.inspect", "aismp.explain", "aismp.alerts",
                "aismp.alerts.review", "aismp.watch", "aismp.analyze", "aismp.memory",
                "aismp.memory.forget", "aismp.model", "aismp.tools", "aismp.context",
                "aismp.reload", "aismp.alerts.receive", "aismp.bypass");

        List<String> missing = required.stream().filter(node -> !declared.contains(node)).toList();
        assertTrue(missing.isEmpty(), "permission nodes missing from plugin.yml: " + missing);
    }

    @Test
    @DisplayName("the tier nodes match the PermissionTier enum")
    void tierNodesMatchEnum() {
        Set<String> declared = rawPermissions().keySet();
        for (io.github.k3n0su.aismp.security.PermissionTier tier
                : io.github.k3n0su.aismp.security.PermissionTier.values()) {
            if (tier.node().isEmpty()) {
                continue;
            }
            assertTrue(declared.contains(tier.node()),
                    "PermissionTier." + tier + " uses node '" + tier.node()
                            + "' which plugin.yml does not declare");
        }
    }

    @Test
    @DisplayName("the tier hierarchy is declared so owner implies admin implies mod")
    @SuppressWarnings("unchecked")
    void tierHierarchyDeclared() {
        Map<String, Object> permissions = rawPermissions();

        Map<String, Object> owner = (Map<String, Object>) permissions.get("aismp.owner");
        Map<String, Object> ownerChildren = (Map<String, Object>) owner.get("children");
        assertNotNull(ownerChildren, "aismp.owner must declare children");
        assertEquals(Boolean.TRUE, ownerChildren.get("aismp.admin"),
                "aismp.owner must imply aismp.admin, or an owner resolves as a lower tier");

        Map<String, Object> admin = (Map<String, Object>) permissions.get("aismp.admin");
        Map<String, Object> adminChildren = (Map<String, Object>) admin.get("children");
        assertNotNull(adminChildren, "aismp.admin must declare children");
        assertEquals(Boolean.TRUE, adminChildren.get("aismp.mod"),
                "aismp.admin must imply aismp.mod");
    }

    @Test
    @DisplayName("no permission except owner and reload defaults to op or true")
    @SuppressWarnings("unchecked")
    void permissionsDefaultClosed() {
        Set<String> allowedOpDefaults = Set.of("aismp.owner", "aismp.reload");

        List<String> tooOpen = new ArrayList<>();
        for (Map.Entry<String, Object> entry : rawPermissions().entrySet()) {
            if (!(entry.getValue() instanceof Map)) {
                continue;
            }
            Object value = ((Map<String, Object>) entry.getValue()).get("default");
            String rendered = String.valueOf(value);
            if ("true".equalsIgnoreCase(rendered)) {
                tooOpen.add(entry.getKey() + " (default: true)");
            } else if ("op".equalsIgnoreCase(rendered) && !allowedOpDefaults.contains(entry.getKey())) {
                tooOpen.add(entry.getKey() + " (default: op)");
            }
        }
        assertTrue(tooOpen.isEmpty(),
                "these nodes are more open than the staff-only design intends: " + tooOpen);
    }

    @Test
    @DisplayName("api-version is set, so the plugin is not treated as legacy")
    void apiVersionSet() {
        assertFalse(load().getString("api-version", "").isBlank());
    }

    @Test
    @DisplayName("integrations are soft dependencies, never hard ones")
    void integrationsAreSoftDependencies() {
        YamlConfiguration yaml = load();
        List<String> hard = yaml.getStringList("depend");
        assertTrue(hard.isEmpty(),
                "AiSMPHelper must have no hard dependencies, found: " + hard);
        assertFalse(yaml.getStringList("softdepend").isEmpty(),
                "integrations should be listed as softdepend for load ordering");
    }
}

package io.github.k3n0su.aismp.tool;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.PolicyEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolFrameworkTest {

    private static PolicyEngine emptyPolicy() {
        return new PolicyEngine(new AiConfig.HardConstraints(
                Set.of(), List.of(), Set.of(), Set.of(), -1, Set.of()));
    }

    private static PolicyEngine policyForbidding(String... tools) {
        return new PolicyEngine(new AiConfig.HardConstraints(
                Set.of(tools), List.of(), Set.of(), Set.of(), -1, Set.of()));
    }

    private static Tool tool(String name, RiskLevel risk, String description, List<String> keywords) {
        return new Tool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return description;
            }

            @Override
            public RiskLevel risk() {
                return risk;
            }

            @Override
            public JsonSchema parameterSchema() {
                return null;
            }

            @Override
            public List<String> keywords() {
                return keywords;
            }

            @Override
            public ActionResult execute(ToolContext context) {
                return ActionResult.success("did nothing");
            }
        };
    }

    @Nested
    @DisplayName("Params coercion")
    class ParamsTests {

        private static Params of(String json) {
            return new Params(JsonParser.parseString(json).getAsJsonObject());
        }

        @Test
        @DisplayName("reads a plain string")
        void readsString() {
            assertEquals("Notch", of("{\"player\":\"Notch\"}").requireString("player"));
        }

        @Test
        @DisplayName("accepts a numeric string where an integer is wanted")
        void coercesNumericString() {
            assertEquals(10, of("{\"n\":\"10\"}").requireInt("n"));
            assertEquals(10, of("{\"n\":10}").requireInt("n"));
            assertEquals(10, of("{\"n\":\"10.0\"}").requireInt("n"));
            assertEquals(10, of("{\"n\":10.4}").requireInt("n"));
        }

        @Test
        @DisplayName("accepts the several spellings a model uses for booleans")
        void coercesBooleans() {
            for (String truthy : new String[]{"true", "\"true\"", "\"yes\"", "\"y\"", "\"on\"",
                    "\"1\"", "\"enable\"", "\"enabled\""}) {
                assertTrue(of("{\"v\":" + truthy + "}").bool("v", false), "should be true: " + truthy);
            }
            for (String falsy : new String[]{"false", "\"false\"", "\"no\"", "\"off\"",
                    "\"0\"", "\"disabled\""}) {
                assertFalse(of("{\"v\":" + falsy + "}").bool("v", true), "should be false: " + falsy);
            }
        }

        @Test
        @DisplayName("falls back for an unrecognised boolean rather than guessing")
        void unrecognisedBooleanFallsBack() {
            assertTrue(of("{\"v\":\"maybe\"}").bool("v", true));
            assertFalse(of("{\"v\":\"maybe\"}").bool("v", false));
        }

        @Test
        @DisplayName("parses durations in every form a model produces")
        void parsesDurations() {
            assertEquals(Duration.ofMinutes(10),
                    of("{\"d\":\"10m\"}").requireDuration("d"));
            assertEquals(Duration.ofMinutes(10),
                    of("{\"d\":\"ten minutes\"}").requireDuration("d"));
            assertEquals(Duration.ofSeconds(30), of("{\"d\":30}").requireDuration("d"));
        }

        @Test
        @DisplayName("accepts a bare string where a list is wanted")
        void coercesSingleValueToList() {
            assertEquals(List.of("Notch"), of("{\"players\":\"Notch\"}").stringList("players"));
            assertEquals(List.of("a", "b"), of("{\"players\":[\"a\",\"b\"]}").stringList("players"));
        }

        @Test
        @DisplayName("drops blank entries from a list")
        void dropsBlankListEntries() {
            assertEquals(List.of("a"), of("{\"xs\":[\"a\",\"\",\"  \"]}").stringList("xs"));
        }

        @Test
        @DisplayName("a missing required parameter names itself and what was expected")
        void missingRequiredParameterIsDescriptive() {
            ToolException thrown = assertThrows(ToolException.class,
                    () -> of("{}").requireString("player"));
            assertTrue(thrown.getMessage().contains("player"), thrown.getMessage());
            assertTrue(thrown.getMessage().contains("required"), thrown.getMessage());
            assertTrue(thrown.isRecoverable(), "a bad parameter is worth retrying");
        }

        @Test
        @DisplayName("treats JSON null and blank as absent")
        void nullAndBlankAreAbsent() {
            assertFalse(of("{\"x\":null}").has("x"));
            assertTrue(of("{\"x\":\"  \"}").optString("x").isEmpty());
            assertEquals("fallback", of("{}").string("x", "fallback"));
        }

        @Test
        @DisplayName("clamps an integer to a range rather than failing")
        void clampsToRange() {
            assertEquals(64, of("{\"n\":9999}").intInRange("n", 10, 1, 64));
            assertEquals(1, of("{\"n\":-5}").intInRange("n", 10, 1, 64));
            assertEquals(10, of("{}").intInRange("n", 10, 1, 64));
        }

        @Test
        @DisplayName("matches an enum case-insensitively and tolerates hyphens")
        void coercesEnums() {
            assertEquals(RiskLevel.READ_ONLY, of("{\"r\":\"read_only\"}")
                    .requireEnum("r", RiskLevel.class));
            assertEquals(RiskLevel.READ_ONLY, of("{\"r\":\"READ-ONLY\"}")
                    .requireEnum("r", RiskLevel.class));
            assertEquals(RiskLevel.DESTRUCTIVE, of("{\"r\":\"destructive\"}")
                    .requireEnum("r", RiskLevel.class));
        }

        @Test
        @DisplayName("an invalid enum value lists every valid option")
        void invalidEnumListsOptions() {
            ToolException thrown = assertThrows(ToolException.class,
                    () -> of("{\"r\":\"nonsense\"}").requireEnum("r", RiskLevel.class));
            assertTrue(thrown.getMessage().contains("read_only"), thrown.getMessage());
            assertTrue(thrown.getMessage().contains("destructive"), thrown.getMessage());
        }
    }

    @Nested
    @DisplayName("ToolRegistry")
    class RegistryTests {

        @Test
        @DisplayName("rejects a duplicate name instead of shadowing silently")
        void rejectsDuplicates() {
            ToolRegistry registry = new ToolRegistry()
                    .register(tool("world_time", RiskLevel.LOW, "Set time.", List.of()));
            assertThrows(IllegalStateException.class, () -> registry.register(
                    tool("world_time", RiskLevel.LOW, "Also set time.", List.of())));
        }

        @Test
        @DisplayName("rejects a malformed name, keeping the catalogue consistent")
        void rejectsBadNames() {
            ToolRegistry registry = new ToolRegistry();
            assertThrows(IllegalArgumentException.class,
                    () -> registry.register(tool("WorldTime", RiskLevel.LOW, "x", List.of())));
            assertThrows(IllegalArgumentException.class,
                    () -> registry.register(tool("world-time", RiskLevel.LOW, "x", List.of())));
        }

        @Test
        @DisplayName("rejects a tool with no description")
        void rejectsMissingDescription() {
            assertThrows(IllegalArgumentException.class, () -> new ToolRegistry()
                    .register(tool("world_time", RiskLevel.LOW, "  ", List.of())));
        }

        @Test
        @DisplayName("withholds tools above the requester's tier")
        void filtersByTier() {
            ToolRegistry registry = new ToolRegistry()
                    .register(tool("info_read", RiskLevel.READ_ONLY, "Read.", List.of()))
                    .register(tool("world_set", RiskLevel.LOW, "Mutate.", List.of()))
                    .register(tool("world_delete", RiskLevel.DESTRUCTIVE, "Destroy.", List.of()));

            List<String> asMod = registry.availableNamesFor(PermissionTier.MOD, emptyPolicy());
            assertEquals(List.of("info_read"), asMod,
                    "a moderator must not be offered mutating tools");

            List<String> asAdmin = registry.availableNamesFor(PermissionTier.ADMIN, emptyPolicy());
            assertTrue(asAdmin.contains("world_set"));
            assertFalse(asAdmin.contains("world_delete"),
                    "destructive tools are owner-only");

            List<String> asOwner = registry.availableNamesFor(PermissionTier.OWNER, emptyPolicy());
            assertEquals(3, asOwner.size());
        }

        @Test
        @DisplayName("withholds tools the operator forbade, so they are never described to the model")
        void filtersByPolicy() {
            ToolRegistry registry = new ToolRegistry()
                    .register(tool("world_set", RiskLevel.LOW, "Mutate.", List.of()))
                    .register(tool("world_delete", RiskLevel.DESTRUCTIVE, "Destroy.", List.of()));

            List<String> names = registry.availableNamesFor(
                    PermissionTier.OWNER, policyForbidding("world_delete"));
            assertEquals(List.of("world_set"), names);
        }

        @Test
        @DisplayName("withholds unavailable tools rather than offering a certain failure")
        void filtersByAvailability() {
            Tool unavailable = new Tool() {
                @Override
                public String name() {
                    return "luckperms_group";
                }

                @Override
                public String description() {
                    return "Needs LuckPerms.";
                }

                @Override
                public RiskLevel risk() {
                    return RiskLevel.READ_ONLY;
                }

                @Override
                public JsonSchema parameterSchema() {
                    return null;
                }

                @Override
                public boolean isAvailable() {
                    return false;
                }

                @Override
                public ActionResult execute(ToolContext context) {
                    return ActionResult.success("");
                }
            };
            ToolRegistry registry = new ToolRegistry()
                    .register(tool("info_read", RiskLevel.READ_ONLY, "Read.", List.of()))
                    .register(unavailable);

            assertEquals(List.of("info_read"),
                    registry.availableNamesFor(PermissionTier.OWNER, emptyPolicy()));
        }

        @Test
        @DisplayName("refuses to produce an empty enum, which no output could satisfy")
        void emptyAvailabilityThrows() {
            ToolRegistry registry = new ToolRegistry()
                    .register(tool("world_delete", RiskLevel.DESTRUCTIVE, "Destroy.", List.of()));
            IllegalStateException thrown = assertThrows(IllegalStateException.class,
                    () -> registry.availableNamesFor(PermissionTier.MOD, emptyPolicy()));
            assertTrue(thrown.getMessage().contains("moderator"), thrown.getMessage());
        }

        @Test
        @DisplayName("finds tools case-insensitively")
        void findsCaseInsensitively() {
            ToolRegistry registry = new ToolRegistry()
                    .register(tool("world_time", RiskLevel.LOW, "Set time.", List.of()));
            assertTrue(registry.find("world_time").isPresent());
            assertTrue(registry.find("WORLD_TIME").isPresent());
            assertTrue(registry.find("nope").isEmpty());
            assertTrue(registry.find(null).isEmpty());
        }
    }

    @Nested
    @DisplayName("ToolRelevanceScorer")
    class ScorerTests {

        private final ToolRelevanceScorer scorer = new ToolRelevanceScorer();

        @Test
        @DisplayName("ranks a keyword match above an unrelated tool")
        void ranksKeywordMatchFirst() {
            List<Tool> tools = List.of(
                    tool("player_ban", RiskLevel.HIGH, "Ban a player.", List.of("ban", "punish")),
                    tool("world_time", RiskLevel.LOW, "Set the time.",
                            List.of("time", "day", "night", "daytime")));

            List<Tool> ranked = scorer.rank(tools, "make it daytime please");
            assertEquals("world_time", ranked.get(0).name());
        }

        @Test
        @DisplayName("matches operator phrasing that shares no words with the description")
        void matchesColloquialPhrasing() {
            List<Tool> tools = List.of(
                    tool("entity_kill", RiskLevel.MEDIUM, "Remove entities.", List.of("kill", "clear")),
                    tool("world_time", RiskLevel.LOW, "Set the world time.",
                            List.of("light", "dark", "day", "night", "sun")));

            assertEquals("world_time", scorer.rank(tools, "can you make it light out").get(0).name());
        }

        @Test
        @DisplayName("ignores stop words so common phrasing does not match everything")
        void ignoresStopWords() {
            Set<String> tokens = ToolRelevanceScorer.tokenize("why is the server so slow");
            assertFalse(tokens.contains("the"));
            assertFalse(tokens.contains("is"));
            assertFalse(tokens.contains("server"));
            assertTrue(tokens.contains("slow"));
        }

        @Test
        @DisplayName("matches singular and plural forms")
        void matchesPlurals() {
            Set<String> tokens = ToolRelevanceScorer.tokenize("list the worlds");
            assertTrue(tokens.contains("world"));
            assertTrue(tokens.contains("worlds"));
        }

        @Test
        @DisplayName("stems -ing so 'lagging' matches a tool keyed on 'lag'")
        void stemsIngForms() {
            assertEquals("lag", ToolRelevanceScorer.stem("lagging"));
            assertEquals("run", ToolRelevanceScorer.stem("running"));
            assertEquals("teleport", ToolRelevanceScorer.stem("teleporting"));
            assertTrue(ToolRelevanceScorer.tokenize("why is it lagging").contains("lag"));
        }

        @Test
        @DisplayName("stems -ed and -s without mangling short or double-s words")
        void stemsConservatively() {
            assertEquals("bann", ToolRelevanceScorer.stem("banned"));
            assertEquals("world", ToolRelevanceScorer.stem("worlds"));
            assertEquals("class", ToolRelevanceScorer.stem("class"));
            assertEquals("is", ToolRelevanceScorer.stem("is"));
            assertEquals("tps", ToolRelevanceScorer.stem("tps"));
        }

        @Test
        @DisplayName("a lag question reaches the entity-count tool after stemming")
        void lagQuestionReachesEntityTool() {
            List<Tool> tools = List.of(
                    tool("player_ban", RiskLevel.HIGH, "Ban a player.", List.of("ban")),
                    tool("entity_count", RiskLevel.READ_ONLY, "Count entities by type.",
                            List.of("lag", "entities", "mobs")));

            assertEquals("entity_count",
                    scorer.rank(tools, "the server is lagging badly").get(0).name());
        }

        @Test
        @DisplayName("splits tool names so a bare noun matches")
        void matchesNameTokens() {
            List<Tool> tools = List.of(
                    tool("player_ban", RiskLevel.HIGH, "Remove access.", List.of()),
                    tool("world_time", RiskLevel.LOW, "Adjust.", List.of()));
            assertEquals("world_time", scorer.rank(tools, "change the time").get(0).name());
        }

        @Test
        @DisplayName("is stable for equal scores and for a blank request")
        void isStable() {
            List<Tool> tools = List.of(
                    tool("a_one", RiskLevel.LOW, "Nothing relevant.", List.of()),
                    tool("b_two", RiskLevel.LOW, "Nothing relevant.", List.of()));

            assertEquals(List.of("a_one", "b_two"),
                    scorer.rank(tools, "completely unrelated xyzzy").stream().map(Tool::name).toList());
            assertEquals(List.of("a_one", "b_two"),
                    scorer.rank(tools, "").stream().map(Tool::name).toList());
        }
    }

    @Nested
    @DisplayName("ToolCatalogueRenderer")
    class RendererTests {

        private final ToolCatalogueRenderer renderer = new ToolCatalogueRenderer();

        private static List<Tool> manyTools(int count) {
            List<Tool> tools = new java.util.ArrayList<>();
            for (int i = 0; i < count; i++) {
                tools.add(tool("group" + i + "_action", RiskLevel.LOW,
                        "Does something moderately well described for tool number " + i + ".",
                        List.of("thing" + i)));
            }
            return tools;
        }

        @Test
        @DisplayName("respects the token budget")
        void respectsBudget() {
            String rendered = renderer.render(manyTools(80), "do a thing", 400);
            int estimated = io.github.k3n0su.aismp.ai.impl.TokenEstimator.estimate(rendered);
            assertTrue(estimated <= 500,
                    "rendered " + estimated + " tokens against a 400 budget");
        }

        @Test
        @DisplayName("states how many tools were omitted rather than dropping them silently")
        void statesOmissions() {
            String rendered = renderer.render(manyTools(80), "do a thing", 300);
            assertTrue(rendered.contains("more tools not listed"), rendered);
            assertTrue(rendered.contains("tool_search"),
                    "should tell the model how to find the rest");
        }

        @Test
        @DisplayName("gives the most relevant tools full parameter detail")
        void detailsRelevantTools() {
            Tool withParams = new Tool() {
                @Override
                public String name() {
                    return "player_teleport";
                }

                @Override
                public String description() {
                    return "Teleport a player.";
                }

                @Override
                public RiskLevel risk() {
                    return RiskLevel.LOW;
                }

                @Override
                public JsonSchema parameterSchema() {
                    return JsonSchema.object("t")
                            .stringProperty("player", "Who to move.", true)
                            .stringProperty("target", "Where to.", false)
                            .build();
                }

                @Override
                public List<String> keywords() {
                    return List.of("teleport", "tp", "move");
                }

                @Override
                public ActionResult execute(ToolContext context) {
                    return ActionResult.success("");
                }
            };

            String rendered = renderer.render(List.of(withParams), "teleport Steve to spawn", 2000);
            assertTrue(rendered.contains("player_teleport"));
            assertTrue(rendered.contains("parameters:"), rendered);
            assertTrue(rendered.contains("player"), rendered);
            assertTrue(rendered.contains("target:string?"), rendered);
        }

        @Test
        @DisplayName("marks tools that will require confirmation")
        void marksConfirmation() {
            String rendered = renderer.render(
                    List.of(tool("world_delete", RiskLevel.DESTRUCTIVE, "Delete a world.",
                            List.of("delete"))),
                    "delete a world", 2000);
            assertTrue(rendered.toLowerCase().contains("confirmation"), rendered);
        }

        @Test
        @DisplayName("compacts a schema to name, type and required-ness")
        void compactsSchema() {
            String compact = ToolCatalogueRenderer.compactSchema(JsonSchema.object("t")
                    .stringProperty("player", "Who.", true)
                    .integerProperty("amount", "How many.", 1, 64, false)
                    .enumProperty("mode", "Which mode.", List.of("add", "remove"), true)
                    .build().json());

            assertTrue(compact.contains("player:string"), compact);
            assertTrue(compact.contains("amount:integer?"), compact);
            assertTrue(compact.contains("mode=add|remove"), compact);
        }

        @Test
        @DisplayName("survives a malformed schema without breaking prompt construction")
        void survivesMalformedSchema() {
            assertEquals("(schema unavailable)",
                    ToolCatalogueRenderer.compactSchema("{not valid json"));
        }

        @Test
        @DisplayName("reports an empty catalogue plainly")
        void handlesEmptyCatalogue() {
            assertTrue(renderer.render(List.of(), "anything", 1000).contains("No tools"));
        }

        @Test
        @DisplayName("search reports a miss rather than returning nothing")
        void searchReportsMiss() {
            assertTrue(renderer.search(manyTools(5), "nonexistentcapability", 5)
                    .contains("No tools match"));
        }

        @Test
        @DisplayName("describe names a tool that does not exist or is not permitted")
        void describeReportsUnknown() {
            String described = renderer.describe(manyTools(2), List.of("not_a_tool"));
            assertTrue(described.contains("no such tool"), described);
        }
    }

    @Nested
    @DisplayName("registered builtin tools")
    class BuiltinConformanceTests {

        private static ToolRegistry builtins() {
            ToolCatalogueRenderer renderer = new ToolCatalogueRenderer();
            ToolRegistry registry = new ToolRegistry();
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.InfoTools.all());
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.WorldTools.all());
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.PlayerTools.all());
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.ModerationTools.all());
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.ServerTools.all(null));
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.MemoryTools.all(null));
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.BehaviorTools.all(null, null));
            registry.registerAll(io.github.k3n0su.aismp.tool.builtin.MetaTools.all(registry, renderer));
            return registry;
        }

        @Test
        @DisplayName("every builtin registers without conflict")
        void allRegister() {
            assertTrue(builtins().size() >= 30,
                    "expected the full tool set, got " + builtins().size());
        }

        @Test
        @DisplayName("every mutating tool declares a tier at or above its risk floor")
        void mutatingToolsAreGated() {
            for (Tool tool : builtins().all()) {
                if (tool.risk() == RiskLevel.READ_ONLY) {
                    continue;
                }
                assertTrue(tool.requiredTier().satisfies(tool.risk().minimumTier()),
                        tool.name() + " requires " + tool.requiredTier()
                                + " but its risk level demands at least " + tool.risk().minimumTier());
            }
        }

        @Test
        @DisplayName("no tool affecting the server is reachable from the moderation tier")
        void moderatorsCannotAffectTheServer() {
            for (Tool tool : builtins().availableFor(PermissionTier.MOD, emptyPolicy())) {
                assertFalse(tool.risk().affectsServerState(),
                        tool.name() + " is offered to moderators but can affect the server");
            }
        }

        @Test
        @DisplayName("destructive tools are owner-only and always confirmed")
        void destructiveToolsAreOwnerOnly() {
            List<Tool> destructive = builtins().all().stream()
                    .filter(tool -> tool.risk() == RiskLevel.DESTRUCTIVE)
                    .toList();
            assertFalse(destructive.isEmpty(), "expected at least one destructive tool");

            for (Tool tool : destructive) {
                assertEquals(PermissionTier.OWNER, tool.requiredTier(),
                        tool.name() + " is destructive and must be owner-only");
                assertTrue(tool.risk().confirmationIsMandatory(),
                        tool.name() + " must not be exemptible from confirmation");
                assertFalse(builtins().availableFor(PermissionTier.ADMIN, emptyPolicy())
                                .contains(tool),
                        tool.name() + " must not be offered to administrators");
            }
        }

        @Test
        @DisplayName("every tool carries keywords so relevance ranking can find it")
        void toolsHaveKeywords() {
            List<String> missing = new java.util.ArrayList<>();
            for (Tool tool : builtins().all()) {
                if (tool.keywords().isEmpty() && tool.parameterSchema() != null) {
                    missing.add(tool.name());
                }
            }
            assertTrue(missing.isEmpty(), "these tools have no keywords: " + missing);
        }

        @Test
        @DisplayName("every schema is a closed object with described properties")
        void schemasAreWellFormed() {
            for (Tool tool : builtins().all()) {
                JsonSchema schema = tool.parameterSchema();
                if (schema == null) {
                    continue;
                }
                JsonObject root = JsonParser.parseString(schema.json()).getAsJsonObject();
                assertFalse(root.get("additionalProperties").getAsBoolean(),
                        tool.name() + " must not allow additional properties");

                JsonObject properties = root.getAsJsonObject("properties");
                for (var entry : properties.entrySet()) {
                    JsonObject property = entry.getValue().getAsJsonObject();
                    assertTrue(property.has("description"),
                            tool.name() + "." + entry.getKey() + " has no description");
                    assertFalse(property.get("description").getAsString().isBlank(),
                            tool.name() + "." + entry.getKey() + " has a blank description");
                }
            }
        }

        @Test
        @DisplayName("every builtin describes itself in a full sentence")
        void descriptionsAreUsable() {
            for (Tool tool : builtins().all()) {
                String description = tool.description();
                assertTrue(description.length() > 25,
                        tool.name() + " has a description too terse to choose by: " + description);
                assertTrue(description.endsWith(".") || description.endsWith("?"),
                        tool.name() + " description should be a sentence: " + description);
            }
        }

        @Test
        @DisplayName("every read-only builtin is safe for the moderation tier")
        void readOnlyToolsAreModAccessible() {
            List<Tool> forMod = builtins().availableFor(PermissionTier.MOD, emptyPolicy());
            assertTrue(forMod.size() >= 12,
                    "moderators should see every read-only tool, saw " + forMod.size());
            for (Tool tool : forMod) {
                assertFalse(tool.risk().affectsServerState(),
                        tool.name() + " should not be able to affect the server");
            }
        }

        @Test
        @DisplayName("note-taking is permitted for moderators but still recorded as a write")
        void noteTakingIsModAccessibleButHonest() {
            assertEquals(PermissionTier.MOD, RiskLevel.PLUGIN_DATA.minimumTier());
            assertTrue(RiskLevel.PLUGIN_DATA.mutates(), "it does write state, and should say so");
            assertFalse(RiskLevel.PLUGIN_DATA.affectsServerState());
            assertFalse(RiskLevel.PLUGIN_DATA.requiresConfirmation());
        }

        @Test
        @DisplayName("time-of-day naming covers the full daily cycle")
        void timeOfDayNaming() {
            assertEquals("sunrise", io.github.k3n0su.aismp.tool.builtin.InfoTools.describeTimeOfDay(0));
            assertEquals("midday", io.github.k3n0su.aismp.tool.builtin.InfoTools.describeTimeOfDay(6000));
            assertEquals("night", io.github.k3n0su.aismp.tool.builtin.InfoTools.describeTimeOfDay(14000));
            assertEquals("midnight", io.github.k3n0su.aismp.tool.builtin.InfoTools.describeTimeOfDay(18000));
            assertEquals("midday", io.github.k3n0su.aismp.tool.builtin.InfoTools.describeTimeOfDay(30000));
        }
    }

    @Nested
    @DisplayName("ActionResult")
    class ActionResultTests {

        @Test
        @DisplayName("observations are prefixed so a denial cannot read as a success")
        void observationsArePrefixed() {
            assertTrue(ActionResult.success("set time").toObservation().startsWith("OK:"));
            assertTrue(ActionResult.denied("no").toObservation().startsWith("DENIED:"));
            assertTrue(ActionResult.failed("broke").toObservation().startsWith("FAILED:"));
            assertTrue(ActionResult.noOp("already").toObservation().startsWith("ALREADY DONE:"));
        }

        @Test
        @DisplayName("a partial result warns against repeating the successful part")
        void partialWarnsAgainstRepeating() {
            String observation = ActionResult.partial("moved 8 of 12", List.of("a", "b")).toObservation();
            assertTrue(observation.contains("Do not repeat"), observation);
        }

        @Test
        @DisplayName("a confirmation result tells the model not to retry it itself")
        void confirmationTellsModelToStop() {
            String observation = ActionResult.needsConfirmation("will delete world", "ABC123")
                    .toObservation();
            assertTrue(observation.contains("do not attempt it again"), observation);
            assertFalse(ActionResult.needsConfirmation("x", "T").isTerminal());
        }

        @Test
        @DisplayName("only success and partial count as having changed something")
        void changedSomething() {
            assertTrue(ActionResult.success("x").changedSomething());
            assertTrue(ActionResult.partial("x", List.of()).changedSomething());
            assertFalse(ActionResult.noOp("x").changedSomething());
            assertFalse(ActionResult.failed("x").changedSomething());
            assertFalse(ActionResult.denied("x").changedSomething());
        }
    }

    @Nested
    @DisplayName("RiskLevel")
    class RiskLevelTests {

        @Test
        @DisplayName("destructive actions can never be exempted from confirmation")
        void destructiveConfirmationIsMandatory() {
            assertTrue(RiskLevel.DESTRUCTIVE.confirmationIsMandatory());
            assertFalse(RiskLevel.HIGH.confirmationIsMandatory());
            assertTrue(RiskLevel.HIGH.requiresConfirmation());
        }

        @Test
        @DisplayName("read-only actions never need confirmation and never mutate")
        void readOnlyIsFree() {
            assertFalse(RiskLevel.READ_ONLY.requiresConfirmation());
            assertFalse(RiskLevel.READ_ONLY.mutates());
            assertTrue(RiskLevel.LOW.mutates());
        }

        @Test
        @DisplayName("the tier floor rises with risk")
        void tierFloorRisesWithRisk() {
            assertEquals(PermissionTier.MOD, RiskLevel.READ_ONLY.minimumTier());
            assertEquals(PermissionTier.ADMIN, RiskLevel.LOW.minimumTier());
            assertEquals(PermissionTier.OWNER, RiskLevel.DESTRUCTIVE.minimumTier());
        }
    }
}

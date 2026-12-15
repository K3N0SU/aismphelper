package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;
import io.github.k3n0su.aismp.util.GameRuleLookup;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.GameRules;
import org.bukkit.World;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

public final class WorldTools {

    private WorldTools() {
    }

    public static List<Tool> all() {
        return List.of(
                worldTime(),
                worldWeather(),
                worldDifficulty(),
                worldGamerule(),
                worldPvp());
    }

    private static Optional<Long> namedTime(String value) {
        return switch (value.toLowerCase(Locale.ROOT).strip()) {
            case "day", "daytime", "morning", "sunrise", "dawn", "light" -> Optional.of(1000L);
            case "noon", "midday" -> Optional.of(6000L);
            case "sunset", "dusk", "evening" -> Optional.of(12000L);
            case "night", "nighttime", "dark" -> Optional.of(13000L);
            case "midnight" -> Optional.of(18000L);
            default -> Optional.empty();
        };
    }

    public static Tool worldTime() {
        return SimpleTool.named("world_time", RiskLevel.LOW)
                .describe("Set the time of day in a world. Accepts day, noon, sunset, night, midnight, "
                        + "or a raw tick number from 0 to 23999.")
                .keywords("time", "day", "night", "daytime", "noon", "midnight", "dark", "light",
                        "morning", "evening", "sunrise", "sunset", "dawn", "dusk")
                .schema(JsonSchema.object("world_time")
                        .stringProperty("value",
                                "One of: day, noon, sunset, night, midnight; or a tick number 0-23999.",
                                true)
                        .stringProperty("world", "World name. Defaults to your current world.", false)
                        .build())
                .examples("{\"value\":\"day\"}", "{\"value\":\"night\",\"world\":\"world_nether\"}")
                .body(context -> {
                    World world = context.resolveWorldOrDefault("world");
                    String value = context.params().requireString("value");

                    long ticks = namedTime(value).orElseGet(() -> {
                        try {
                            return Long.parseLong(value.strip());
                        } catch (NumberFormatException e) {
                            throw new ToolException("'" + value + "' is not a time. Use day, noon, "
                                    + "sunset, night, midnight, or a tick number from 0 to 23999.");
                        }
                    });

                    if (ticks < 0 || ticks > 23999) {
                        long clamped = Math.max(0, Math.min(23999, ticks));
                        context.note("clamped " + ticks + " to " + clamped);
                        ticks = clamped;
                    }

                    long before = world.getTime();
                    world.setTime(ticks);
                    return ActionResult.successUndoable(
                            "Set the time in " + world.getName() + " to " + ticks
                                    + " (" + InfoTools.describeTimeOfDay(ticks) + ").",
                            "world_time with value " + before);
                })
                .build();
    }

    public static Tool worldWeather() {
        return SimpleTool.named("world_weather", RiskLevel.LOW)
                .describe("Set the weather in a world to clear, rain, or thunder.")
                .keywords("weather", "rain", "raining", "storm", "thunder", "clear", "sunny", "sun")
                .schema(JsonSchema.object("world_weather")
                        .enumProperty("value", "The weather to set.",
                                List.of("clear", "rain", "thunder"), true)
                        .stringProperty("world", "World name. Defaults to your current world.", false)
                        .integerProperty("duration_seconds",
                                "How long it lasts before the weather cycle resumes.", 1, 1_000_000, false)
                        .build())
                .examples("{\"value\":\"clear\"}", "{\"value\":\"thunder\",\"duration_seconds\":300}")
                .body(context -> {
                    World world = context.resolveWorldOrDefault("world");
                    String value = context.params().requireString("value").toLowerCase(Locale.ROOT);
                    int seconds = context.params().intInRange("duration_seconds", 600, 1, 1_000_000);
                    int ticks = seconds * 20;

                    boolean wasStorm = world.hasStorm();
                    boolean wasThunder = world.isThundering();

                    switch (value) {
                        case "clear", "sun", "sunny" -> {
                            world.setStorm(false);
                            world.setThundering(false);
                            world.setWeatherDuration(ticks);
                        }
                        case "rain", "raining" -> {
                            world.setStorm(true);
                            world.setThundering(false);
                            world.setWeatherDuration(ticks);
                        }
                        case "thunder", "storm" -> {
                            world.setStorm(true);
                            world.setThundering(true);
                            world.setWeatherDuration(ticks);
                            world.setThunderDuration(ticks);
                        }
                        default -> throw new ToolException("'" + value
                                + "' is not a weather type. Use clear, rain, or thunder.");
                    }
                    return ActionResult.successUndoable(
                            "Set the weather in " + world.getName() + " to " + value
                                    + " for " + seconds + " seconds.",
                            "world_weather with value "
                                    + (wasThunder ? "thunder" : wasStorm ? "rain" : "clear"));
                })
                .build();
    }

    public static Tool worldDifficulty() {
        return SimpleTool.named("world_difficulty", RiskLevel.LOW)
                .describe("Set a world's difficulty to peaceful, easy, normal, or hard. Note that "
                        + "peaceful removes all hostile mobs currently in the world.")
                .keywords("difficulty", "peaceful", "easy", "normal", "hard", "mobs", "hostile")
                .schema(JsonSchema.object("world_difficulty")
                        .enumProperty("value", "The difficulty to set.",
                                List.of("peaceful", "easy", "normal", "hard"), true)
                        .stringProperty("world", "World name. Defaults to your current world.", false)
                        .build())
                .body(context -> {
                    World world = context.resolveWorldOrDefault("world");
                    Difficulty difficulty = context.params()
                            .requireEnum("value", Difficulty.class);
                    Difficulty before = world.getDifficulty();
                    world.setDifficulty(difficulty);

                    String summary = "Set the difficulty in " + world.getName() + " to "
                            + difficulty.name().toLowerCase(Locale.ROOT) + ".";
                    if (difficulty == Difficulty.PEACEFUL) {
                        summary += " All hostile mobs in that world have been removed.";
                    }
                    return ActionResult.successUndoable(summary,
                            "world_difficulty with value " + before.name().toLowerCase(Locale.ROOT));
                })
                .build();
    }

    public static Tool worldGamerule() {
        return SimpleTool.named("world_gamerule", RiskLevel.LOW)
                .describe("Set a gamerule in a world, such as keepInventory, mobGriefing, or "
                        + "doDaylightCycle. Use gamerule_list first if unsure of the exact name.")
                .keywords("gamerule", "rule", "keepinventory", "mobgriefing", "daylight", "cycle",
                        "firetick", "naturalregeneration", "pvp")
                .schema(JsonSchema.object("world_gamerule")
                        .stringProperty("rule", "The exact gamerule name, e.g. keepInventory.", true)
                        .stringProperty("value", "The new value: true, false, or a number.", true)
                        .stringProperty("world", "World name. Defaults to your current world.", false)
                        .build())
                .examples("{\"rule\":\"keepInventory\",\"value\":\"true\"}")
                .body(context -> {
                    World world = context.resolveWorldOrDefault("world");
                    String ruleName = context.params().requireString("rule");
                    String value = context.params().requireString("value");

                    GameRule<?> rule = GameRuleLookup.resolve(ruleName);
                    if (rule == null) {
                        for (String candidate : world.getGameRules()) {
                            if (candidate.equalsIgnoreCase(ruleName)) {
                                rule = GameRuleLookup.resolve(candidate);
                                break;
                            }
                        }
                    }
                    if (rule == null) {
                        throw new ToolException("There is no gamerule called '" + ruleName
                                + "'. Use gamerule_list to see the valid names.", false);
                    }

                    Object before = world.getGameRuleValue(rule);
                    if (!applyGameRule(world, rule, value)) {
                        throw new ToolException("'" + value + "' is not a valid value for "
                                + GameRuleLookup.name(rule) + ", which expects a "
                                + rule.getType().getSimpleName().toLowerCase(Locale.ROOT) + ".");
                    }
                    return ActionResult.successUndoable(
                            "Set " + GameRuleLookup.name(rule) + " to " + value + " in " + world.getName() + ".",
                            "world_gamerule " + GameRuleLookup.name(rule) + " back to " + before);
                })
                .build();
    }

    @SuppressWarnings("unchecked")
    private static boolean applyGameRule(World world, GameRule<?> rule, String value) {
        if (rule.getType() == Boolean.class) {
            String normalised = value.strip().toLowerCase(Locale.ROOT);
            Boolean parsed = switch (normalised) {
                case "true", "yes", "on", "1", "enable", "enabled" -> Boolean.TRUE;
                case "false", "no", "off", "0", "disable", "disabled" -> Boolean.FALSE;
                default -> null;
            };
            if (parsed == null) {
                return false;
            }
            return world.setGameRule((GameRule<Boolean>) rule, parsed);
        }
        if (rule.getType() == Integer.class) {
            try {
                return world.setGameRule((GameRule<Integer>) rule,
                        Integer.parseInt(value.strip()));
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    public static Tool worldPvp() {
        return SimpleTool.named("world_pvp", RiskLevel.LOW)
                .describe("Enable or disable player-versus-player combat in a world.")
                .keywords("pvp", "combat", "fighting", "damage", "players")
                .schema(JsonSchema.object("world_pvp")
                        .booleanProperty("enabled", "True to allow PvP, false to prevent it.", true)
                        .stringProperty("world", "World name. Defaults to your current world.", false)
                        .build())
                .body(context -> {
                    World world = context.resolveWorldOrDefault("world");
                    boolean enabled = context.params().bool("enabled", true);
                    boolean before = Boolean.TRUE.equals(world.getGameRuleValue(GameRules.PVP));

                    if (before == enabled) {
                        return ActionResult.noOp("PvP was already "
                                + (enabled ? "enabled" : "disabled") + " in " + world.getName() + ".");
                    }
                    world.setGameRule(GameRules.PVP, enabled);
                    return ActionResult.successUndoable(
                            (enabled ? "Enabled" : "Disabled") + " PvP in " + world.getName() + ".",
                            "world_pvp with enabled " + before);
                })
                .build();
    }
}

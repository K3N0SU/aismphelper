package io.github.k3n0su.aismp.tool.builtin;

import io.github.k3n0su.aismp.ai.JsonSchema;
import io.github.k3n0su.aismp.execution.AsyncWorkers;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.tool.ActionResult;
import io.github.k3n0su.aismp.tool.RiskLevel;
import io.github.k3n0su.aismp.tool.Tool;
import io.github.k3n0su.aismp.tool.ToolException;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class WorldLifecycleTools {

    private static final int DELETE_ATTEMPTS = 5;
    private static final long DELETE_RETRY_MS = 400;

    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger("AiSMPHelper");

    private WorldLifecycleTools() {
    }

    public static List<Tool> all(AsyncWorkers workers) {
        return List.of(
                worldCreate(),
                worldDelete(workers));
    }

    public static Tool worldCreate() {
        return SimpleTool.named("world_create", RiskLevel.HIGH)
                .describe("Create a new world, or load an existing world folder that is not currently "
                        + "loaded. Generating a new world takes several seconds and briefly affects "
                        + "server performance.")
                .keywords("create world", "new world", "generate", "make a world", "load world",
                        "add world", "flat world", "void world", "nether", "end")
                .tier(PermissionTier.ADMIN)
                .schema(JsonSchema.object("world_create")
                        .stringProperty("name",
                                "Folder-safe world name: letters, digits, underscore and hyphen only.",
                                true)
                        .stringProperty("environment",
                                "normal, nether or the_end. Defaults to normal.", false)
                        .stringProperty("type",
                                "normal, flat, largebiomes or amplified. Defaults to normal.", false)
                        .stringProperty("seed", "Optional seed; omit for a random one.", false)
                        .build())
                .examples("{\"name\":\"creative_plots\",\"type\":\"flat\"}",
                        "{\"name\":\"resource_world\",\"environment\":\"normal\"}")
                .body(context -> {
                    String name = validName(context.params().requireString("name"));

                    if (Bukkit.getWorld(name) != null) {
                        throw ToolException.notPossible("A world named '" + name
                                + "' is already loaded. Nothing was created.");
                    }
                    context.requireHealthyTps("creating a world");

                    WorldCreator creator = new WorldCreator(name)
                            .environment(environment(context.params().string("environment", "normal")))
                            .type(worldType(context.params().string("type", "normal")));

                    context.params().optString("seed").ifPresent(seed -> {
                        try {
                            creator.seed(Long.parseLong(seed.strip()));
                        } catch (NumberFormatException e) {
                            creator.seed(seed.hashCode());
                        }
                    });

                    boolean existedOnDisk = Files.isDirectory(
                            Bukkit.getWorldContainer().toPath().resolve(name));

                    World created = creator.createWorld();
                    if (created == null) {
                        throw ToolException.notPossible("The server refused to create the world '" + name
                                + "'. Check the console: a generator may have failed, or the world "
                                + "folder may be unwritable. Nothing was created.");
                    }

                    return new ActionResult(ActionResult.Status.SUCCESS,
                            (existedOnDisk ? "Loaded the existing world '" : "Created the world '")
                                    + name + "' (" + created.getEnvironment().name()
                                    .toLowerCase(Locale.ROOT) + ", seed " + created.getSeed()
                                    + "). It is loaded now but will NOT be loaded again after a restart "
                                    + "unless a world-management plugin such as Multiverse keeps it. "
                                    + "Say that plainly rather than implying it is permanent.",
                            "World folder: " + created.getWorldFolder(),
                            List.of(), List.of(name),
                            "Ask to delete the world, though that destroys anything built in it.");
                })
                .build();
    }

    public static Tool worldDelete(AsyncWorkers workers) {
        return SimpleTool.named("world_delete", RiskLevel.DESTRUCTIVE)
                .describe("Permanently delete a world and its folder from disk. This cannot be undone "
                        + "and destroys everything built in it. Requires confirmation.")
                .keywords("delete world", "remove world", "destroy world", "wipe world",
                        "get rid of world", "reset world")
                .tier(PermissionTier.OWNER)
                .schema(JsonSchema.object("world_delete")
                        .stringProperty("name", "The exact name of the world to delete.", true)
                        .stringProperty("move_players_to",
                                "World to move any players in it to. Defaults to the primary world.",
                                false)
                        .build())
                .examples("{\"name\":\"old_resource_world\"}")
                .body(context -> {
                    String name = context.params().requireString("name");
                    World world = Bukkit.getWorld(name);
                    if (world == null) {
                        throw ToolException.notPossible("No loaded world is named '" + name
                                + "'. Only a loaded world can be deleted safely, because the server "
                                + "must unload it first.");
                    }

                    List<World> worlds = Bukkit.getWorlds();
                    if (world.equals(worlds.get(0))) {
                        throw ToolException.notPossible("'" + name + "' is the primary world. Deleting "
                                + "it would leave the server unable to start, so this is refused "
                                + "outright rather than offered with a confirmation.");
                    }

                    World destination = resolveDestination(context.params()
                            .string("move_players_to", ""), worlds.get(0));

                    Path folder = world.getWorldFolder().toPath().toAbsolutePath();

                    world.setAutoSave(false);

                    int moved = 0;
                    for (Player player : List.copyOf(world.getPlayers())) {
                        player.teleport(destination.getSpawnLocation());
                        moved++;
                    }

                    if (!Bukkit.unloadWorld(world, false)) {
                        world.setAutoSave(true);
                        throw ToolException.notPossible("The server refused to unload '" + name
                                + "', so nothing was deleted and the world is untouched. Another plugin "
                                + "may be holding it. " + (moved > 0 ? moved
                                + " player(s) were moved to " + destination.getName()
                                + " and have not been moved back." : ""));
                    }

                    workers.io().execute(() -> {
                        long sizeBytes = directorySize(folder);
                        boolean removed = deleteWithRetries(folder);
                        LOGGER.info(removed
                                ? "Deleted world folder " + folder + " (" + formatBytes(sizeBytes) + ")."
                                : "Could not fully delete world folder " + folder + "; the server may "
                                + "still hold file handles. It must be removed by hand before a world of "
                                + "that name can be created again.");
                    });

                    return new ActionResult(ActionResult.Status.SUCCESS,
                            "Unloaded '" + name + "' and started deleting its folder"
                                    + (moved > 0 ? ". " + moved + " player(s) were moved to "
                                    + destination.getName() : "")
                                    + ". This is permanent and nothing built in that world can be "
                                    + "recovered.",
                            "Deleting " + folder + " in the background; the console will report the size "
                                    + "removed. If the folder is still present afterwards, the server was "
                                    + "still holding a file handle and it must be removed by hand before a "
                                    + "world of that name can be created again.",
                            List.of(), List.of(name), null);
                })
                .build();
    }

    private static boolean deleteWithRetries(Path root) {
        for (int attempt = 1; attempt <= DELETE_ATTEMPTS; attempt++) {
            if (deleteTree(root)) {
                return true;
            }
            try {
                Thread.sleep(DELETE_RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private static boolean deleteTree(Path root) {
        if (!Files.exists(root)) {
            return true;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException e) {
            return false;
        }
        return !Files.exists(root);
    }

    private static World resolveDestination(String requested, World fallback) {
        if (requested.isBlank()) {
            return fallback;
        }
        World destination = Bukkit.getWorld(requested);
        return destination == null ? fallback : destination;
    }

    private static String validName(String raw) {
        String name = raw.strip();
        if (!name.matches("[A-Za-z0-9_-]{1,32}")) {
            throw ToolException.missingParameter("name",
                    "1 to 32 characters of letters, digits, underscore or hyphen only; '" + raw
                            + "' is not, and anything else risks escaping the world folder");
        }
        return name;
    }

    private static World.Environment environment(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT).strip().replace("-", "_")) {
            case "nether", "the_nether", "hell" -> World.Environment.NETHER;
            case "the_end", "end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
    }

    private static WorldType worldType(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT).strip().replace("_", "")) {
            case "flat", "superflat" -> WorldType.FLAT;
            case "largebiomes", "large" -> WorldType.LARGE_BIOMES;
            case "amplified" -> WorldType.AMPLIFIED;
            default -> WorldType.NORMAL;
        };
    }

    private static long directorySize(Path root) {
        if (root == null || !Files.exists(root)) {
            return -1;
        }
        try (var paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile).mapToLong(path -> {
                try {
                    return Files.size(path);
                } catch (IOException e) {
                    return 0L;
                }
            }).sum();
        } catch (IOException e) {
            return -1;
        }
    }

    private static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "an unknown amount";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double value = bytes / 1024.0;
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }
}

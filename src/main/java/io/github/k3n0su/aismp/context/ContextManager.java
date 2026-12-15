package io.github.k3n0su.aismp.context;

import io.github.k3n0su.aismp.ai.impl.TokenEstimator;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.metrics.ServerInventory;
import io.github.k3n0su.aismp.util.Clock;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class ContextManager {

    private final Supplier<AiConfig> config;
    private final MetricsManager metrics;
    private final Clock clock;

    private final AtomicReference<Snapshot> cached = new AtomicReference<>();

    public ContextManager(Supplier<AiConfig> config, MetricsManager metrics, Clock clock) {
        this.config = config;
        this.metrics = metrics;
        this.clock = clock;
    }

    public String current() {
        Snapshot snapshot = cached.get();
        long now = clock.monotonicMillis();
        long ttl = config.get().context().cacheTtl().toMillis();

        if (snapshot != null && now - snapshot.collectedAtMillis < ttl) {
            return snapshot.rendered;
        }
        String rendered = collect();
        cached.set(new Snapshot(rendered, now));
        return rendered;
    }

    public String cachedOnly() {
        Snapshot snapshot = cached.get();
        return snapshot == null
                ? "(server context has not been collected yet)"
                : snapshot.rendered;
    }

    public void invalidate() {
        cached.set(null);
    }

    private String collect() {
        AiConfig cfg = config.get();
        int budget = cfg.context().maxTokens();
        StringBuilder out = new StringBuilder(2048);
        List<String> omitted = new ArrayList<>();

        out.append("=== CURRENT SERVER STATE ===\n");

        List<String> serverInfo = cfg.directives().serverInfo();
        if (!serverInfo.isEmpty()) {
            out.append("About this server (stated by the operator):\n");
            for (String line : serverInfo) {
                out.append("- ").append(line).append('\n');
            }
            out.append('\n');
        }

        out.append("Performance: ").append(metrics.current().toContextLine()).append("\n\n");

        int spent = TokenEstimator.estimate(out.toString());

        String players = renderPlayers(cfg);
        if (spent + TokenEstimator.estimate(players) < budget) {
            out.append(players);
            spent += TokenEstimator.estimate(players);
        } else {
            omitted.add("the player list");
        }

        String worlds = renderWorlds();
        if (spent + TokenEstimator.estimate(worlds) < budget) {
            out.append(worlds);
            spent += TokenEstimator.estimate(worlds);
        } else {
            omitted.add("world details");
        }

        String platform = renderPlatform();
        if (spent + TokenEstimator.estimate(platform) < budget) {
            out.append(platform);
        } else {
            omitted.add("platform and plugin details");
        }

        if (!omitted.isEmpty()) {
            out.append("\nNOTE: omitted from this summary to fit the context window: ")
                    .append(String.join(", ", omitted))
                    .append(". Use the read-only tools to fetch any of it if you need it.\n");
        }
        return out.toString();
    }

    private String renderPlayers(AiConfig cfg) {
        var online = new ArrayList<>(Bukkit.getOnlinePlayers());
        StringBuilder out = new StringBuilder();
        out.append("Players online (").append(online.size()).append("):\n");

        if (online.isEmpty()) {
            out.append("- none\n");
            return out.append('\n').toString();
        }

        int limit = cfg.context().maxPlayersListed();
        int shown = 0;
        for (Player player : online) {
            if (shown >= limit) {
                out.append("- ...and ").append(online.size() - shown)
                        .append(" more; use player_list for the full set\n");
                break;
            }
            out.append("- ").append(player.getName())
                    .append(" (").append(player.getWorld().getName()).append(", ")
                    .append(player.getGameMode().name().toLowerCase(Locale.ROOT)).append(", ")
                    .append(player.getPing()).append("ms");
            if (player.isOp()) {
                out.append(", OP");
            }
            out.append(")\n");
            shown++;
        }
        return out.append('\n').toString();
    }

    private String renderWorlds() {
        StringBuilder out = new StringBuilder();
        out.append("Worlds:\n");
        for (World world : Bukkit.getWorlds()) {
            out.append("- ").append(world.getName())
                    .append(" (").append(world.getEnvironment().name().toLowerCase(Locale.ROOT))
                    .append("): ").append(world.getPlayers().size()).append(" players, ")
                    .append(world.getChunkCount()).append(" chunks, ")
                    .append(world.getEntityCount()).append(" entities, time ")
                    .append(world.getTime())
                    .append(world.hasStorm() ? ", raining" : "")
                    .append('\n');
        }
        return out.append('\n').toString();
    }

    private String renderPlatform() {
        ServerInventory inventory = ServerInventory.collect(clock.epochMillis());
        StringBuilder out = new StringBuilder();
        out.append("Platform: Minecraft ").append(inventory.minecraftVersion())
                .append(" on ").append(inventory.serverBrand())
                .append(", Java ").append(inventory.javaVersion())
                .append(", ").append(inventory.enabledPluginCount()).append(" plugin(s) enabled")
                .append(", whitelist ").append(inventory.whitelistEnabled() ? "on" : "off")
                .append('\n');

        if (!inventory.incompatibleDatapacks().isEmpty()) {
            out.append("WARNING: version-mismatched datapack(s): ")
                    .append(String.join(", ", inventory.incompatibleDatapacks().stream()
                            .map(ServerInventory.DatapackInfo::name).toList()))
                    .append('\n');
        }
        return out.toString();
    }

    public int estimatedTokens() {
        return TokenEstimator.estimate(cachedOnly());
    }

    public boolean hasSnapshot() {
        return cached.get() != null;
    }

    private record Snapshot(String rendered, long collectedAtMillis) {
    }
}

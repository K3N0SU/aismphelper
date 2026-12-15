package io.github.k3n0su.aismp.tool;

import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.metrics.MetricsManager;
import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.SecurityManager;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ToolContext {

    private final CommandSender requester;
    private final PermissionTier tier;
    private final Params params;
    private final AiConfig config;
    private final SecurityManager security;
    private final MetricsManager metrics;
    private final String requestId;
    private final List<String> notes = new ArrayList<>();

    public ToolContext(CommandSender requester, PermissionTier tier, Params params, AiConfig config,
                       SecurityManager security, MetricsManager metrics, String requestId) {
        this.requester = requester;
        this.tier = tier;
        this.params = params;
        this.config = config;
        this.security = security;
        this.metrics = metrics;
        this.requestId = requestId;
    }

    public CommandSender requester() {
        return requester;
    }

    public PermissionTier tier() {
        return tier;
    }

    public Params params() {
        return params;
    }

    public AiConfig config() {
        return config;
    }

    public SecurityManager security() {
        return security;
    }

    public MetricsManager metrics() {
        return metrics;
    }

    public String requestId() {
        return requestId;
    }

    public void note(String note) {
        notes.add(note);
    }

    public List<String> notes() {
        return List.copyOf(notes);
    }

    public Player resolvePlayer(String name) {
        Player player = Bukkit.getPlayerExact(name);
        if (player == null) {
            player = Bukkit.getPlayer(name);
        }
        if (player == null) {
            throw ToolException.playerNotFound(name);
        }
        var decision = security.policy().checkPlayerTarget(player.getName());
        if (decision.denied()) {
            throw new ToolException(decision.reason(), false);
        }
        return player;
    }

    public World resolveWorld(String name) {
        World world = Bukkit.getWorld(name);
        if (world == null) {
            for (World candidate : Bukkit.getWorlds()) {
                if (candidate.getName().equalsIgnoreCase(name)) {
                    world = candidate;
                    break;
                }
            }
        }
        if (world == null) {
            throw ToolException.worldNotFound(name);
        }
        var decision = security.policy().checkWorldTarget(world.getName());
        if (decision.denied()) {
            throw new ToolException(decision.reason(), false);
        }
        return world;
    }

    public World resolveWorldOrDefault(String key) {
        return params.optString(key)
                .map(this::resolveWorld)
                .orElseGet(() -> requester instanceof Player player
                        ? player.getWorld()
                        : Bukkit.getWorlds().get(0));
    }

    public List<Player> resolvePlayers(String specification) {
        List<Player> resolved = new ArrayList<>();
        String spec = specification == null ? "" : specification.strip();
        String lower = spec.toLowerCase(Locale.ROOT);

        if (spec.isEmpty() || lower.equals("all") || lower.equals("everyone")
                || lower.equals("*") || lower.equals("@a")) {
            resolved.addAll(Bukkit.getOnlinePlayers());
        } else {
            for (String part : spec.split(",")) {
                String name = part.strip();
                if (name.isEmpty()) {
                    continue;
                }
                Player player = Bukkit.getPlayerExact(name);
                if (player == null) {
                    player = Bukkit.getPlayer(name);
                }
                if (player == null) {
                    throw ToolException.playerNotFound(name);
                }
                resolved.add(player);
            }
        }

        List<Player> permitted = new ArrayList<>(resolved.size());
        for (Player player : resolved) {
            if (security.policy().checkPlayerTarget(player.getName()).denied()) {
                note("skipped protected player " + player.getName());
            } else {
                permitted.add(player);
            }
        }

        if (permitted.isEmpty()) {
            throw ToolException.notPossible(resolved.isEmpty()
                    ? "No players are online to act on."
                    : "Every matching player is protected by an operator constraint.");
        }

        var capDecision = security.policy().checkAffectedPlayers(permitted.size());
        if (capDecision.denied()) {
            throw new ToolException(capDecision.reason(), false);
        }
        return permitted;
    }

    public void requireHealthyTps(String what) {
        var snapshot = metrics.current();
        double minimum = config.security().minTpsForHeavyOps();
        if (snapshot.tpsHealth() == io.github.k3n0su.aismp.metrics.ServerMetrics.Health.NOT_APPLICABLE) {
            return;
        }
        if (snapshot.tps1m() < minimum) {
            throw ToolException.notPossible(String.format(Locale.ROOT,
                    "Refusing to %s: TPS is %.2f, below the %.1f minimum for expensive operations. "
                            + "That would make the performance problem worse.",
                    what, snapshot.tps1m(), minimum));
        }
    }

    public ToolContext withParams(Params replacement) {
        return new ToolContext(requester, tier, replacement, config, security, metrics, requestId);
    }
}

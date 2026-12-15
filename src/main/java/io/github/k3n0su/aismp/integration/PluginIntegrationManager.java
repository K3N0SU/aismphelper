package io.github.k3n0su.aismp.integration;

import io.github.k3n0su.aismp.Lifecycle;
import io.github.k3n0su.aismp.config.AiConfig;
import io.github.k3n0su.aismp.integration.adapter.BlueMapAdapter;
import io.github.k3n0su.aismp.integration.adapter.CitizensAdapter;
import io.github.k3n0su.aismp.integration.adapter.CoreProtectAdapter;
import io.github.k3n0su.aismp.integration.adapter.DiscordSrvAdapter;
import io.github.k3n0su.aismp.integration.adapter.DynmapAdapter;
import io.github.k3n0su.aismp.integration.adapter.EssentialsAdapter;
import io.github.k3n0su.aismp.integration.adapter.FloodgateAdapter;
import io.github.k3n0su.aismp.integration.adapter.GeyserAdapter;
import io.github.k3n0su.aismp.integration.adapter.LuckPermsAdapter;
import io.github.k3n0su.aismp.integration.adapter.PlaceholderApiAdapter;
import io.github.k3n0su.aismp.integration.adapter.SparkAdapter;
import io.github.k3n0su.aismp.integration.adapter.VaultAdapter;
import io.github.k3n0su.aismp.integration.adapter.WorldEditAdapter;
import io.github.k3n0su.aismp.integration.adapter.WorldGuardAdapter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

public final class PluginIntegrationManager implements Lifecycle {

    private final Supplier<AiConfig> config;
    private final Logger logger;

    private final Map<String, IntegrationAdapter> adapters = new LinkedHashMap<>();

    private final LuckPermsAdapter luckPerms;
    private final VaultAdapter vault;
    private final EssentialsAdapter essentials;
    private final WorldGuardAdapter worldGuard;
    private final WorldEditAdapter worldEdit;
    private final CoreProtectAdapter coreProtect;
    private final PlaceholderApiAdapter placeholders;
    private final CitizensAdapter citizens;
    private final DiscordSrvAdapter discord;
    private final DynmapAdapter dynmap;
    private final BlueMapAdapter blueMap;
    private final GeyserAdapter geyser;
    private final FloodgateAdapter floodgate;
    private final SparkAdapter spark;

    public PluginIntegrationManager(Supplier<AiConfig> config, Logger logger) {
        this.config = config;
        this.logger = logger;

        Supplier<String> mapUrl = () -> config.get().integrations().mapUrl();

        this.luckPerms = new LuckPermsAdapter();
        this.vault = new VaultAdapter();
        this.essentials = new EssentialsAdapter();
        this.worldGuard = new WorldGuardAdapter();
        this.worldEdit = new WorldEditAdapter();
        this.coreProtect = new CoreProtectAdapter();
        this.placeholders = new PlaceholderApiAdapter();
        this.citizens = new CitizensAdapter();
        this.discord = new DiscordSrvAdapter();
        this.dynmap = new DynmapAdapter(mapUrl);
        this.blueMap = new BlueMapAdapter(mapUrl);
        this.geyser = new GeyserAdapter();
        this.floodgate = new FloodgateAdapter();
        this.spark = new SparkAdapter();

        register("luckperms", luckPerms);
        register("vault", vault);
        register("essentialsx", essentials);
        register("worldguard", worldGuard);
        register("worldedit", worldEdit);
        register("coreprotect", coreProtect);
        register("placeholderapi", placeholders);
        register("citizens", citizens);
        register("discordsrv", discord);
        register("dynmap", dynmap);
        register("bluemap", blueMap);
        register("floodgate", floodgate);
        register("geyser", geyser);
        register("spark", spark);
    }

    private void register(String name, IntegrationAdapter adapter) {
        adapters.put(name, adapter);
    }

    @Override
    public String name() {
        return "PluginIntegrationManager";
    }

    @Override
    public void start() {
        if (!config.get().integrations().enabled()) {
            logger.info("Third-party integrations are disabled in configuration.");
            return;
        }
        attachAll();
    }

    @Override
    public void stop() {
        adapters.values().forEach(IntegrationAdapter::detach);
    }

    public void attachAll() {
        AiConfig.Integrations cfg = config.get().integrations();
        List<String> available = new ArrayList<>();
        List<String> mismatched = new ArrayList<>();
        int absent = 0;
        int disabled = 0;

        for (Map.Entry<String, IntegrationAdapter> entry : adapters.entrySet()) {
            IntegrationAdapter adapter = entry.getValue();
            if (!cfg.allows(entry.getKey())) {
                adapter.detach();
                disabled++;
                continue;
            }

            String report = adapter.attach();
            if (adapter.isAvailable()) {
                available.add(report);
            } else if (adapter.unavailableReason().startsWith("not installed")) {
                absent++;
            } else {
                mismatched.add(report);
            }
        }

        if (available.isEmpty() && mismatched.isEmpty()) {
            logger.info("No third-party integrations detected. Everything works without them.");
        } else {
            logger.info("Integrations: " + available.size() + " available, " + mismatched.size()
                    + " unusable, " + absent + " not installed"
                    + (disabled > 0 ? ", " + disabled + " disabled in config" : "") + ".");
        }
        available.forEach(report -> logger.info("  + " + report));
        mismatched.forEach(report -> logger.warning("  ! " + report));
    }

    public void onPluginEnabled(String pluginName) {
        AiConfig.Integrations cfg = config.get().integrations();
        if (!cfg.enabled()) {
            return;
        }
        adapters.forEach((key, adapter) -> {
            if (adapter.pluginName().equalsIgnoreCase(pluginName) && cfg.allows(key)) {
                String report = adapter.attach();
                if (adapter.isAvailable()) {
                    logger.info("Integration attached: " + report);
                } else {
                    logger.warning("Integration could not attach: " + report);
                }
            }
        });
        if (!pluginName.equalsIgnoreCase("Vault") && cfg.allows("vault")
                && !vault.isAvailable()) {
            vault.attach();
        }
    }

    public void onPluginDisabled(String pluginName) {
        adapters.forEach((key, adapter) -> {
            if (adapter.pluginName().equalsIgnoreCase(pluginName) && adapter.isAvailable()) {
                adapter.detach();
                logger.info("Integration detached: " + pluginName + " was disabled.");
            }
        });
    }

    public boolean has(Capability capability) {
        return adapters.values().stream().anyMatch(adapter -> adapter.provides(capability));
    }

    public Optional<String> providerOf(Capability capability) {
        return adapters.values().stream()
                .filter(adapter -> adapter.provides(capability))
                .map(IntegrationAdapter::pluginName)
                .findFirst();
    }

    public List<Capability> availableCapabilities() {
        List<Capability> out = new ArrayList<>();
        for (Capability capability : Capability.values()) {
            if (has(capability)) {
                out.add(capability);
            }
        }
        return out;
    }

    public boolean isBedrockPlayer(UUID playerId) {
        return floodgate.isBedrockPlayer(playerId) || geyser.isBedrockPlayer(playerId);
    }

    public boolean canDetectBedrock() {
        return has(Capability.BEDROCK_DETECTION);
    }

    public boolean isNpc(org.bukkit.entity.Entity entity) {
        return citizens.isNpc(entity);
    }

    public List<String> describeAll() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, IntegrationAdapter> entry : adapters.entrySet()) {
            IntegrationAdapter adapter = entry.getValue();
            out.add(config.get().integrations().allows(entry.getKey())
                    ? adapter.describe()
                    : adapter.pluginName() + ": disabled in config");
        }
        return out;
    }

    public String summary() {
        if (!config.get().integrations().enabled()) {
            return "disabled in configuration";
        }
        long count = adapters.values().stream().filter(IntegrationAdapter::isAvailable).count();
        if (count == 0) {
            return "none detected";
        }
        List<String> names = new ArrayList<>();
        adapters.values().stream()
                .filter(IntegrationAdapter::isAvailable)
                .forEach(adapter -> names.add(adapter.pluginName()));
        return count + " available: " + String.join(", ", names);
    }

    public Optional<IntegrationAdapter> adapter(String key) {
        return Optional.ofNullable(adapters.get(key.toLowerCase(Locale.ROOT)));
    }

    public LuckPermsAdapter luckPerms() {
        return luckPerms;
    }

    public VaultAdapter vault() {
        return vault;
    }

    public EssentialsAdapter essentials() {
        return essentials;
    }

    public WorldGuardAdapter worldGuard() {
        return worldGuard;
    }

    public WorldEditAdapter worldEdit() {
        return worldEdit;
    }

    public CoreProtectAdapter coreProtect() {
        return coreProtect;
    }

    public PlaceholderApiAdapter placeholders() {
        return placeholders;
    }

    public DiscordSrvAdapter discord() {
        return discord;
    }

    public SparkAdapter spark() {
        return spark;
    }

    public Optional<String> mapLink(org.bukkit.Location location) {
        Optional<String> fromDynmap = dynmap.linkTo(location);
        return fromDynmap.isPresent() ? fromDynmap : blueMap.linkTo(location);
    }
}

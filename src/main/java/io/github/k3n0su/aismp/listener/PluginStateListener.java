package io.github.k3n0su.aismp.listener;

import io.github.k3n0su.aismp.integration.PluginIntegrationManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;

public final class PluginStateListener implements Listener {

    private final PluginIntegrationManager integrations;
    private final String ownName;

    public PluginStateListener(PluginIntegrationManager integrations, String ownName) {
        this.integrations = integrations;
        this.ownName = ownName;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPluginEnable(PluginEnableEvent event) {
        String name = event.getPlugin().getName();
        if (name.equals(ownName)) {
            return;
        }
        integrations.onPluginEnabled(name);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPluginDisable(PluginDisableEvent event) {
        String name = event.getPlugin().getName();
        if (name.equals(ownName)) {
            return;
        }
        integrations.onPluginDisabled(name);
    }
}

package io.github.k3n0su.aismp.listener;

import io.github.k3n0su.aismp.tool.builtin.ModerationTools;
import io.github.k3n0su.aismp.util.Text;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class ModerationListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!ModerationTools.isMuted(event.getPlayer().getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage(Text.prefixedMm(
                "<red>You are muted and cannot send chat messages.</red>"));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!ModerationTools.isFrozen(event.getPlayer().getUniqueId())) {
            return;
        }
        if (event.hasChangedBlock()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (ModerationTools.isFrozen(event.getPlayer().getUniqueId())) {
            ModerationTools.setFrozen(event.getPlayer().getUniqueId(), false);
        }
    }
}

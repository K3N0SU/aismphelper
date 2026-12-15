package io.github.k3n0su.aismp.security;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

import java.util.function.Predicate;

public final class TierResolver {

    private TierResolver() {
    }

    public static PermissionTier resolve(Predicate<String> holder) {
        if (holder.test(PermissionTier.OWNER.node())) {
            return PermissionTier.OWNER;
        }
        if (holder.test(PermissionTier.ADMIN.node())) {
            return PermissionTier.ADMIN;
        }
        if (holder.test(PermissionTier.MOD.node())) {
            return PermissionTier.MOD;
        }
        return PermissionTier.NONE;
    }

    public static PermissionTier resolve(CommandSender sender) {
        if (sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender) {
            return PermissionTier.OWNER;
        }
        if (sender instanceof Player player) {
            return resolve(player::hasPermission);
        }
        return PermissionTier.NONE;
    }

    public static boolean allows(CommandSender sender, PermissionTier required) {
        return resolve(sender).satisfies(required);
    }
}

package io.github.k3n0su.aismp.command;

import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.security.TierResolver;
import io.github.k3n0su.aismp.util.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

import java.util.Optional;
import java.util.UUID;

public final class CommandContext {

    private final CommandSender sender;
    private final String label;
    private final String[] args;
    private final PermissionTier tier;

    public CommandContext(CommandSender sender, String label, String[] args) {
        this.sender = sender;
        this.label = label;
        this.args = args.clone();
        this.tier = TierResolver.resolve(sender);
    }

    public CommandSender sender() {
        return sender;
    }

    public String label() {
        return label;
    }

    public String[] args() {
        return args.clone();
    }

    public int argCount() {
        return args.length;
    }

    public String arg(int index) {
        return index >= 0 && index < args.length ? args[index] : "";
    }

    public String argLower(int index) {
        return arg(index).toLowerCase(java.util.Locale.ROOT);
    }

    public String joinFrom(int index) {
        if (index >= args.length) {
            return "";
        }
        return String.join(" ", java.util.Arrays.copyOfRange(args, index, args.length));
    }

    public int intArg(int index, int fallback) {
        try {
            return Integer.parseInt(arg(index));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public Optional<Player> player() {
        return sender instanceof Player p ? Optional.of(p) : Optional.empty();
    }

    public boolean isConsole() {
        return sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender;
    }

    public boolean isRemoteConsole() {
        return sender instanceof RemoteConsoleCommandSender;
    }

    public Optional<UUID> senderUuid() {
        return player().map(Player::getUniqueId);
    }

    public String senderName() {
        if (isRemoteConsole()) {
            return "RCON";
        }
        if (sender instanceof ConsoleCommandSender) {
            return "CONSOLE";
        }
        return sender.getName();
    }

    public PermissionTier tier() {
        return tier;
    }

    public boolean has(String permission) {
        return sender.hasPermission(permission);
    }

    public void reply(Component component) {
        sender.sendMessage(component);
    }

    public void replyMm(String miniMessage) {
        sender.sendMessage(Text.prefixedMm(miniMessage));
    }

    public void replyRaw(String miniMessage) {
        sender.sendMessage(Text.mm(miniMessage));
    }

    public void replyError(String miniMessage) {
        sender.sendMessage(Text.prefixedMm("<red>" + miniMessage + "</red>"));
    }

    public void replySuccess(String miniMessage) {
        sender.sendMessage(Text.prefixedMm("<green>" + miniMessage + "</green>"));
    }

    public CommandContext shift(int count) {
        if (count <= 0) {
            return this;
        }
        String[] remaining = count >= args.length
                ? new String[0]
                : java.util.Arrays.copyOfRange(args, count, args.length);
        return new CommandContext(sender, label, remaining);
    }
}

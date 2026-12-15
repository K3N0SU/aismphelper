package io.github.k3n0su.aismp.command;

import io.github.k3n0su.aismp.security.PermissionTier;
import io.github.k3n0su.aismp.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AiCommand implements CommandExecutor, TabCompleter {

    private final Logger logger;
    private final Map<String, SubCommand> byName = new LinkedHashMap<>();
    private final List<SubCommand> ordered = new ArrayList<>();
    private NaturalLanguageHandler naturalLanguage;

    public AiCommand(Logger logger) {
        this.logger = logger;
    }

    public interface NaturalLanguageHandler {
        void handle(CommandContext ctx, String request);
    }

    public void register(SubCommand sub) {
        byName.put(sub.name().toLowerCase(Locale.ROOT), sub);
        for (String alias : sub.aliases()) {
            byName.put(alias.toLowerCase(Locale.ROOT), sub);
        }
        ordered.add(sub);
    }

    public void setNaturalLanguageHandler(NaturalLanguageHandler handler) {
        this.naturalLanguage = handler;
    }

    public List<SubCommand> subcommands() {
        return List.copyOf(ordered);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        CommandContext root = new CommandContext(sender, label, args);

        if (!root.tier().hasAccess()) {
            root.replyError("You do not have access to the AI administrator.");
            return true;
        }

        if (args.length == 0) {
            sendHelp(root);
            return true;
        }

        SubCommand sub = byName.get(args[0].toLowerCase(Locale.ROOT));
        if (sub != null) {
            dispatch(root, sub);
            return true;
        }

        String request = root.joinFrom(0);
        if (naturalLanguage == null) {
            root.replyError("Natural language requests are not available yet. "
                    + "Run <white>/" + label + "</white> on its own to list the available subcommands.");
            return true;
        }
        try {
            naturalLanguage.handle(root, request);
        } catch (Throwable t) {
            logger.log(Level.SEVERE, "Natural language handler threw for request: " + request, t);
            root.replyError("Something went wrong handling that request. Check the server console.");
        }
        return true;
    }

    private void dispatch(CommandContext root, SubCommand sub) {
        if (!PermissionGate.allows(root.sender()::hasPermission, sub)) {
            root.replyError("You do not have permission to use <white>" + sub.name() + "</white>.");
            return;
        }
        CommandContext ctx = root.shift(1);
        try {
            sub.execute(ctx);
        } catch (Throwable t) {
            logger.log(Level.SEVERE, "Subcommand '" + sub.name() + "' threw", t);
            ctx.replyError("That command failed. Check the server console for details.");
        }
    }

    private void sendHelp(CommandContext ctx) {
        ctx.replyMm("<gray>AI administrator. Type a request in plain English, "
                + "or use a subcommand.</gray>");
        ctx.replyRaw("  <dark_gray>e.g.</dark_gray> <white>/" + ctx.label()
                + " why is the server lagging?</white>");

        List<SubCommand> visible = PermissionGate.visible(ctx.sender()::hasPermission, ordered);
        if (visible.isEmpty()) {
            return;
        }
        ctx.replyRaw("  <dark_gray>Subcommands:</dark_gray>");
        for (SubCommand sub : visible) {
            ctx.replyRaw("    <aqua>" + sub.usage() + "</aqua> <dark_gray>—</dark_gray> <gray>"
                    + Text.escape(sub.description()) + "</gray>");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        CommandContext root = new CommandContext(sender, alias, args);
        if (!root.tier().hasAccess()) {
            return List.of();
        }

        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return PermissionGate.visibleNames(sender::hasPermission, ordered).stream()
                    .filter(name -> name.startsWith(prefix))
                    .toList();
        }

        SubCommand sub = byName.get(args[0].toLowerCase(Locale.ROOT));
        if (sub == null || !PermissionGate.allows(sender::hasPermission, sub)) {
            return List.of();
        }

        int argsAfterName = args.length - 1;
        if (sub.greedyTail() && argsAfterName > sub.fixedArity()) {
            return List.of();
        }

        String partial = args[args.length - 1].toLowerCase(Locale.ROOT);
        return sub.complete(root.shift(1)).stream()
                .filter(candidate -> candidate.toLowerCase(Locale.ROOT).startsWith(partial))
                .limit(64)
                .toList();
    }

    public static List<String> visiblePlayerNames(CommandSender viewer) {
        List<String> names = new ArrayList<>();
        Player asPlayer = viewer instanceof Player p ? p : null;
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (asPlayer == null || asPlayer.canSee(online)) {
                names.add(online.getName());
            }
        }
        return names;
    }

    public PermissionTier lowestTier() {
        return ordered.stream()
                .map(SubCommand::requiredTier)
                .min(java.util.Comparator.comparingInt(PermissionTier::rank))
                .orElse(PermissionTier.OWNER);
    }
}

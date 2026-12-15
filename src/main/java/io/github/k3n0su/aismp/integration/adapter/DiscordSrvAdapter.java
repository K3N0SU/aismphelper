package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Set;

public final class DiscordSrvAdapter extends AbstractReflectiveAdapter {

    private static final String PLUGIN_CLASS = "github.scarsz.discordsrv.DiscordSRV";
    private static final String UTIL_CLASS = "github.scarsz.discordsrv.util.DiscordUtil";

    private static final int MAX_MESSAGE_CHARS = 1800;

    private volatile Object discordSrv;
    private volatile Method channelForName;
    private volatile Method sendMessage;

    public DiscordSrvAdapter() {
        super("DiscordSRV");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.CHAT_RELAY);
    }

    @Override
    protected String bind(Plugin plugin) {
        Object instance = Reflect.callStatic(PLUGIN_CLASS, "getPlugin").orElse(plugin);
        Method channel = requireByArity(instance.getClass(),
                "getDestinationTextChannelForGameChannelName", 1).orElse(null);
        if (channel == null) {
            return "";
        }
        Method send = Reflect.findClass(UTIL_CLASS)
                .flatMap(type -> Reflect.findMethodByArity(type, "sendMessage", 2))
                .orElse(null);
        if (send == null) {
            return missing("DiscordUtil.sendMessage(TextChannel, String)");
        }

        this.discordSrv = instance;
        this.channelForName = channel;
        this.sendMessage = send;
        return "outbound relay available (send-only; Discord cannot issue AI commands)";
    }

    @Override
    public void detach() {
        super.detach();
        discordSrv = null;
        channelForName = null;
        sendMessage = null;
    }

    public boolean send(String gameChannelName, String message) {
        Object instance = discordSrv;
        Method channel = channelForName;
        Method send = sendMessage;
        if (instance == null || channel == null || send == null || message == null
                || message.isBlank() || !isAvailable()) {
            return false;
        }

        Object textChannel = Reflect.invoke(channel, instance, gameChannelName).orElse(null);
        if (textChannel == null) {
            return false;
        }

        String trimmed = message.length() > MAX_MESSAGE_CHARS
                ? message.substring(0, MAX_MESSAGE_CHARS) + "..."
                : message;
        return Reflect.invokeVoid(send, null, textChannel, trimmed);
    }

    public boolean hasChannel(String gameChannelName) {
        Object instance = discordSrv;
        Method channel = channelForName;
        if (instance == null || channel == null || !isAvailable()) {
            return false;
        }
        return Reflect.invoke(channel, instance, gameChannelName).isPresent();
    }
}

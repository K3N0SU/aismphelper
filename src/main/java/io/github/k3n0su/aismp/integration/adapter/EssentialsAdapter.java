package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class EssentialsAdapter extends AbstractReflectiveAdapter {

    private volatile Object essentials;
    private volatile Method getUser;

    public EssentialsAdapter() {
        super("Essentials");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.PLAYER_STATE);
    }

    @Override
    protected String bind(Plugin plugin) {
        Method lookup = Reflect.findMethod(plugin.getClass(), "getUser", Player.class)
                .or(() -> Reflect.findMethodByArity(plugin.getClass(), "getUser", 1))
                .orElse(null);
        if (lookup == null) {
            return missing("Essentials.getUser(Player)");
        }
        this.essentials = plugin;
        this.getUser = lookup;
        return "AFK, nickname, mute and jail state available";
    }

    @Override
    public void detach() {
        super.detach();
        essentials = null;
        getUser = null;
    }

    public boolean isAfk(Player player) {
        return flag(player, "isAfk");
    }

    public boolean isMuted(Player player) {
        return flag(player, "isMuted");
    }

    public boolean isJailed(Player player) {
        return flag(player, "isJailed");
    }

    public boolean isVanished(Player player) {
        return flag(player, "isVanished");
    }

    public Optional<String> nickname(Player player) {
        return user(player)
                .flatMap(user -> Reflect.findMethod(user.getClass(), "getNickname")
                        .flatMap(method -> Reflect.invokeAs(String.class, method, user)))
                .filter(nick -> !nick.isBlank());
    }

    public List<String> homes(Player player) {
        Optional<Object> maybeUser = user(player);
        if (maybeUser.isEmpty()) {
            return List.of();
        }
        Object user = maybeUser.get();
        return Reflect.findMethod(user.getClass(), "getHomes")
                .flatMap(method -> Reflect.invoke(method, user))
                .filter(Iterable.class::isInstance)
                .map(homes -> {
                    List<String> names = new ArrayList<>();
                    for (Object home : (Iterable<?>) homes) {
                        names.add(String.valueOf(home));
                    }
                    return names;
                })
                .orElse(List.of());
    }

    public String summarise(Player player) {
        if (!isAvailable()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        if (isAfk(player)) {
            parts.add("AFK");
        }
        if (isMuted(player)) {
            parts.add("muted");
        }
        if (isJailed(player)) {
            parts.add("jailed");
        }
        if (isVanished(player)) {
            parts.add("vanished");
        }
        nickname(player).ifPresent(nick -> parts.add("nickname '" + nick + "'"));

        int homeCount = homes(player).size();
        if (homeCount > 0) {
            parts.add(homeCount + " home(s)");
        }
        return parts.isEmpty() ? "nothing notable" : String.join(", ", parts);
    }

    private boolean flag(Player player, String methodName) {
        Optional<Object> maybeUser = user(player);
        if (maybeUser.isEmpty()) {
            return false;
        }
        Object user = maybeUser.get();
        return Reflect.findMethod(user.getClass(), methodName)
                .map(method -> Reflect.booleanResult(method, user, false))
                .orElse(false);
    }

    private Optional<Object> user(Player player) {
        Method lookup = getUser;
        Object plugin = essentials;
        if (lookup == null || plugin == null || player == null || !isAvailable()) {
            return Optional.empty();
        }
        return Reflect.invoke(lookup, plugin, player);
    }
}

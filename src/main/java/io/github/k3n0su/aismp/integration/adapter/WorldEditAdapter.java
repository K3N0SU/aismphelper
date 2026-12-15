package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.Set;

public final class WorldEditAdapter extends AbstractReflectiveAdapter {

    private volatile Object plugin;
    private volatile Method getSession;

    public WorldEditAdapter() {
        super("WorldEdit");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.SELECTION_LOOKUP);
    }

    @Override
    protected String bind(Plugin worldEdit) {
        Method session = Reflect.findMethod(worldEdit.getClass(), "getSession", Player.class)
                .or(() -> Reflect.findMethodByArity(worldEdit.getClass(), "getSession", 1))
                .orElse(null);
        if (session == null) {
            return missing("WorldEditPlugin.getSession(Player)");
        }
        this.plugin = worldEdit;
        this.getSession = session;
        return "selection lookup available (read-only; the AI cannot run WorldEdit operations)";
    }

    @Override
    public void detach() {
        super.detach();
        plugin = null;
        getSession = null;
    }

    public Optional<String> describeSelection(Player player) {
        Method session = getSession;
        Object worldEdit = plugin;
        if (session == null || worldEdit == null || player == null || !isAvailable()) {
            return Optional.empty();
        }

        Object localSession = Reflect.invoke(session, worldEdit, player).orElse(null);
        if (localSession == null) {
            return Optional.empty();
        }

        Object region = Reflect.findMethod(localSession.getClass(), "getSelection")
                .flatMap(method -> Reflect.invoke(method, localSession))
                .or(() -> Reflect.findMethodByArity(localSession.getClass(), "getSelection", 1)
                        .flatMap(method -> Reflect.invoke(method, localSession, (Object) null)))
                .orElse(null);
        if (region == null) {
            return Optional.empty();
        }

        Long volume = Reflect.findMethod(region.getClass(), "getVolume")
                .flatMap(method -> Reflect.invokeAs(Long.class, method, region))
                .orElse(null);
        String type = region.getClass().getSimpleName().replace("Region", "").toLowerCase();

        return Optional.of(volume == null
                ? "a " + type + " selection of unknown size"
                : "a " + type + " selection of " + volume + " block(s)");
    }
}

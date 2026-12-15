package io.github.k3n0su.aismp.integration.adapter;

import io.github.k3n0su.aismp.integration.Capability;
import io.github.k3n0su.aismp.integration.Reflect;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.Set;

public final class VaultAdapter extends AbstractReflectiveAdapter {

    private static final String ECONOMY_CLASS = "net.milkbowl.vault.economy.Economy";
    private static final String PERMISSION_CLASS = "net.milkbowl.vault.permission.Permission";

    private volatile Object economy;
    private volatile Method getBalance;
    private volatile Method currencyPlural;

    private volatile Object permission;
    private volatile Method getPrimaryGroup;

    public VaultAdapter() {
        super("Vault");
    }

    @Override
    public Set<Capability> capabilities() {
        return Set.of(Capability.ECONOMY_BALANCE, Capability.PERMISSION_LOOKUP);
    }

    @Override
    protected String bind(Plugin plugin) {
        StringBuilder found = new StringBuilder();

        bindEconomy().ifPresent(provider -> {
            this.economy = provider;
            this.getBalance = Reflect.findMethod(provider.getClass(), "getBalance", OfflinePlayer.class)
                    .or(() -> Reflect.findMethodByArity(provider.getClass(), "getBalance", 1))
                    .orElse(null);
            this.currencyPlural = Reflect.findMethod(provider.getClass(), "currencyNamePlural")
                    .orElse(null);
            found.append("economy via ").append(provider.getClass().getSimpleName());
        });

        bindPermission().ifPresent(provider -> {
            this.permission = provider;
            this.getPrimaryGroup = Reflect.findMethod(provider.getClass(), "getPrimaryGroup",
                            Player.class)
                    .or(() -> Reflect.findMethodByArity(provider.getClass(), "getPrimaryGroup", 1))
                    .orElse(null);
            if (found.length() > 0) {
                found.append(", ");
            }
            found.append("permissions via ").append(provider.getClass().getSimpleName());
        });

        if (found.length() == 0) {
            return missing("a registered Vault Economy or Permission service "
                    + "(Vault is installed but nothing has registered with it)");
        }
        return found.toString();
    }

    private Optional<Object> bindEconomy() {
        return service(ECONOMY_CLASS);
    }

    private Optional<Object> bindPermission() {
        return service(PERMISSION_CLASS);
    }

    private static Optional<Object> service(String className) {
        return Reflect.findClass(className).flatMap(type -> {
            try {
                RegisteredServiceProvider<?> registration =
                        Bukkit.getServicesManager().getRegistration(type);
                return registration == null
                        ? Optional.empty()
                        : Optional.ofNullable(registration.getProvider());
            } catch (RuntimeException | LinkageError e) {
                return Optional.empty();
            }
        });
    }

    @Override
    public void detach() {
        super.detach();
        economy = null;
        getBalance = null;
        currencyPlural = null;
        permission = null;
        getPrimaryGroup = null;
    }

    public Optional<Double> balance(OfflinePlayer player) {
        Method method = getBalance;
        Object provider = economy;
        if (method == null || provider == null || player == null || !isAvailable()) {
            return Optional.empty();
        }
        return Reflect.invokeAs(Double.class, method, provider, player);
    }

    public String currencyName() {
        Method method = currencyPlural;
        Object provider = economy;
        if (method == null || provider == null || !isAvailable()) {
            return "";
        }
        return Reflect.invokeAs(String.class, method, provider).orElse("");
    }

    public Optional<String> primaryGroup(Player player) {
        Method method = getPrimaryGroup;
        Object provider = permission;
        if (method == null || provider == null || player == null || !isAvailable()) {
            return Optional.empty();
        }
        return Reflect.invokeAs(String.class, method, provider, player)
                .filter(group -> !group.isBlank());
    }

    public boolean hasEconomy() {
        return isAvailable() && economy != null && getBalance != null;
    }

    public boolean hasPermissions() {
        return isAvailable() && permission != null && getPrimaryGroup != null;
    }
}

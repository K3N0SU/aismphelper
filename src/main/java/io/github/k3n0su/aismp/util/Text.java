package io.github.k3n0su.aismp.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public final class Text {

    public static final String PREFIX_TAG = "<gradient:#5B8CFF:#8F5BFF><bold>AI</bold></gradient> <dark_gray>»</dark_gray> ";

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private Text() {
    }

    public static Component mm(String miniMessage) {
        return MINI.deserialize(miniMessage);
    }

    public static Component prefixedMm(String miniMessage) {
        return MINI.deserialize(PREFIX_TAG + miniMessage);
    }

    public static Component prefixed(Component body) {
        return MINI.deserialize(PREFIX_TAG).append(body);
    }

    public static Component plain(String untrusted) {
        return Component.text(untrusted == null ? "" : untrusted);
    }

    public static String escape(String untrusted) {
        return untrusted == null ? "" : MINI.escapeTags(untrusted);
    }

    public static String toPlain(Component component) {
        return component == null ? "" : PLAIN.serialize(component);
    }
}

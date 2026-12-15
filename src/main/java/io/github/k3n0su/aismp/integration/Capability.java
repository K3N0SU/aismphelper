package io.github.k3n0su.aismp.integration;

public enum Capability {

    PERMISSION_LOOKUP("read a player's permission groups"),

    ECONOMY_BALANCE("read a player's balance"),

    PLAYER_STATE("read AFK, nickname, mute and jail state"),

    REGION_LOOKUP("look up protected regions"),

    SELECTION_LOOKUP("read a player's world-edit selection"),

    BLOCK_HISTORY("look up block change history"),

    PLACEHOLDER_RESOLUTION("resolve placeholders"),

    NPC_DETECTION("tell whether an entity is an NPC"),

    BEDROCK_DETECTION("tell whether a player is on Bedrock Edition"),

    CHAT_RELAY("relay a message to a linked chat service"),

    MAP_LINK("produce a web-map link for a location"),

    PROFILING("read detailed performance profiling data");

    private final String description;

    Capability(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}

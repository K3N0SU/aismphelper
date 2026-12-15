package io.github.k3n0su.aismp.behavior;

public enum MetricId {

    CLICK_INTERVAL_CV(Domain.CLICK, Direction.LOWER_IS_SUSPICIOUS, true,
            "click interval consistency",
            "how consistent the gaps between their clicks are"),

    CLICK_RATE(Domain.CLICK, Direction.HIGHER_IS_SUSPICIOUS, true,
            "clicks per second",
            "how fast they click"),

    CLICK_INTERVAL_ENTROPY(Domain.CLICK, Direction.LOWER_IS_SUSPICIOUS, true,
            "click timing variety",
            "how many distinct click rhythms they use"),

    CLICK_TICK_ALIGNMENT(Domain.CLICK, Direction.HIGHER_IS_SUSPICIOUS, true,
            "click tick alignment",
            "how often their clicks land exactly on server tick boundaries"),

    AIM_SMOOTHNESS(Domain.AIM, Direction.LOWER_IS_SUSPICIOUS, false,
            "aim smoothness",
            "how smoothly their view rotates"),

    ROTATION_SPEED(Domain.AIM, Direction.HIGHER_IS_SUSPICIOUS, false,
            "rotation speed",
            "how fast they turn"),

    AIM_QUANTUM(Domain.AIM, Direction.LOWER_IS_SUSPICIOUS, false,
            "mouse sensitivity quantum",
            "whether their view changes in the discrete steps a real mouse produces"),

    AIM_LINEARITY(Domain.AIM, Direction.HIGHER_IS_SUSPICIOUS, false,
            "aim linearity",
            "whether their aim moves in mathematically straight lines"),

    REACTION_TIME(Domain.REACTION, Direction.LOWER_IS_SUSPICIOUS, true,
            "reaction time",
            "how quickly they respond to a target appearing"),

    REACTION_CV(Domain.REACTION, Direction.LOWER_IS_SUSPICIOUS, true,
            "reaction consistency",
            "how consistent their reaction times are"),

    MOVEMENT_CONSISTENCY(Domain.MOVEMENT, Direction.LOWER_IS_SUSPICIOUS, false,
            "movement consistency",
            "how consistent their movement speed is"),

    SPRINT_RESET_CV(Domain.MOVEMENT, Direction.LOWER_IS_SUSPICIOUS, true,
            "sprint reset consistency",
            "how consistently they time sprint resets in combat"),

    JUMP_RATE(Domain.MOVEMENT, Direction.HIGHER_IS_SUSPICIOUS, false,
            "jump frequency",
            "how often they jump"),

    BLOCK_PLACE_CV(Domain.BUILDING, Direction.LOWER_IS_SUSPICIOUS, true,
            "block placement rhythm",
            "how consistent their block placement timing is"),

    BRIDGE_STRAIGHTNESS(Domain.BUILDING, Direction.HIGHER_IS_SUSPICIOUS, false,
            "bridging straightness",
            "how perfectly straight their bridging is"),

    MINING_RHYTHM_CV(Domain.MINING, Direction.LOWER_IS_SUSPICIOUS, true,
            "mining rhythm",
            "how consistent their mining timing is"),

    ORE_DIRECTNESS(Domain.MINING, Direction.HIGHER_IS_SUSPICIOUS, false,
            "ore targeting",
            "how directly they mine toward ores"),

    INVENTORY_CLICK_CV(Domain.INVENTORY, Direction.LOWER_IS_SUSPICIOUS, true,
            "inventory click rhythm",
            "how consistent their inventory interactions are"),

    SWITCH_TO_USE_LATENCY(Domain.INVENTORY, Direction.LOWER_IS_SUSPICIOUS, true,
            "item switch latency",
            "how quickly they act after switching items"),

    PROJECTILE_ACCURACY(Domain.PROJECTILE, Direction.HIGHER_IS_SUSPICIOUS, false,
            "projectile accuracy",
            "how often their arrows and thrown items hit");

    public enum Domain {
        CLICK("clicking"),
        AIM("aiming"),
        REACTION("reactions"),
        MOVEMENT("movement"),
        BUILDING("building"),
        MINING("mining"),
        INVENTORY("inventory use"),
        PROJECTILE("projectiles");

        private final String label;

        Domain(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum Direction {
        HIGHER_IS_SUSPICIOUS,
        LOWER_IS_SUSPICIOUS
    }

    private final Domain domain;
    private final Direction direction;
    private final boolean timingDerived;
    private final String label;
    private final String plainDescription;

    MetricId(Domain domain, Direction direction, boolean timingDerived, String label,
             String plainDescription) {
        this.domain = domain;
        this.direction = direction;
        this.timingDerived = timingDerived;
        this.label = label;
        this.plainDescription = plainDescription;
    }

    public Domain domain() {
        return domain;
    }

    public Direction direction() {
        return direction;
    }

    public boolean isTimingDerived() {
        return timingDerived;
    }

    public String label() {
        return label;
    }

    public String plainDescription() {
        return plainDescription;
    }

    public double suspicionFrom(double zScore) {
        double directed = direction == Direction.LOWER_IS_SUSPICIOUS ? -zScore : zScore;
        return Math.max(0.0, directed);
    }

    public static java.util.List<MetricId> inDomain(Domain domain) {
        java.util.List<MetricId> out = new java.util.ArrayList<>();
        for (MetricId metric : values()) {
            if (metric.domain == domain) {
                out.add(metric);
            }
        }
        return out;
    }
}

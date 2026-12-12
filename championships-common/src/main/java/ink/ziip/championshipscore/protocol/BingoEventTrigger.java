package ink.ziip.championshipscore.protocol;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Stable YAML and manifest keys shared by the card loader and both event observers. */
public enum BingoEventTrigger {
    EAT(Mode.SIGNAL),
    DRINK(Mode.SIGNAL),
    DIE(Mode.SIGNAL),
    TAME(Mode.SIGNAL),
    BREED(Mode.SIGNAL),
    LEASH(Mode.SIGNAL),
    BREAK_ITEM(Mode.SIGNAL),
    PLACE(Mode.SIGNAL),
    USE(Mode.SIGNAL),
    NAME(Mode.SIGNAL),
    TOOT_GOAT_HORN(Mode.SIGNAL),
    REMOVE_EFFECT_MILK(Mode.SIGNAL),
    SHIELD_DISABLED(Mode.SIGNAL),
    SHOOT_FIREWORK_CROSSBOW(Mode.SIGNAL),
    USE_BRUSH(Mode.SIGNAL),
    USE_GOLDEN_DANDELION(Mode.SIGNAL),
    FILL_CAMPFIRE(Mode.SIGNAL),
    CONSTRUCT_COPPER_GOLEM(Mode.SIGNAL),
    ENRAGE(Mode.SIGNAL),
    EXPLODE_END_CRYSTAL(Mode.SIGNAL),

    WEAR(Mode.STATE),
    WEAR_FULL_ENCHANTED(Mode.STATE),
    WEAR_DYED(Mode.STATE),
    EFFECT(Mode.STATE),
    EFFECT_AT_ONCE(Mode.STATE),
    REACH_LEVEL(Mode.STATE),
    REACH(Mode.STATE),
    HUNGER_EMPTY(Mode.STATE),
    SPY(Mode.STATE),
    UNIQUE_COLLECT(Mode.STATE),
    ALL_COLLECT(Mode.STATE),
    STACK_OF_64(Mode.STATE),
    FILL_INVENTORY_UNIQUE(Mode.STATE),
    LEASH_UNIQUE(Mode.STATE),

    CRAFT_UNIQUE(Mode.TRACKED),
    EAT_UNIQUE(Mode.TRACKED),
    EAT_ALL(Mode.TRACKED),
    BREED_UNIQUE(Mode.TRACKED),
    SPY_UNIQUE(Mode.TRACKED),
    COMPOST_UNIQUE(Mode.TRACKED),
    ADVANCEMENT_COUNT(Mode.TRACKED),
    KILL_FAMILY(Mode.TRACKED),
    KILL_UNIQUE(Mode.TRACKED),
    VISIT_BIOMES(Mode.TRACKED),
    WEAR_DURATION(Mode.TRACKED);

    public enum Mode {
        SIGNAL,
        STATE,
        TRACKED
    }

    private static final Map<String, BingoEventTrigger> BY_KEY =
            Arrays.stream(values())
                    .collect(
                            Collectors.toUnmodifiableMap(
                                    BingoEventTrigger::key, Function.identity()));

    private final String key = name().toLowerCase(Locale.ROOT);
    private final Mode mode;

    BingoEventTrigger(Mode mode) {
        this.mode = mode;
    }

    public String key() {
        return key;
    }

    public boolean pollable() {
        return mode != Mode.SIGNAL;
    }

    public static BingoEventTrigger parse(String key) {
        var trigger = key == null ? null : BY_KEY.get(key.toLowerCase(Locale.ROOT));
        if (trigger == null)
            throw new IllegalArgumentException("Unknown Bingo event trigger: " + key);
        return trigger;
    }

    public void validateCount(int count) {
        if (count < 1 || count > 64 || (!pollable() && count != 1))
            throw new IllegalArgumentException(
                    "Invalid count for Bingo event " + key + ": " + count);
    }
}

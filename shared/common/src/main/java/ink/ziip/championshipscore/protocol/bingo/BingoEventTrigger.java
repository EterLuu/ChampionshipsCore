package ink.ziip.championshipscore.protocol.bingo;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    /** The selected members are distinct inventory materials, or biome keys for VISIT_BIOMES. */
    public void validate(String param, int count, long distinctMembers) {
        validateCount(count);
        String value = param.toUpperCase(Locale.ROOT);
        boolean supported =
                switch (this) {
                    case EAT, TAME, BREED, LEASH, BREAK_ITEM, EFFECT, SPY ->
                            !value.isBlank() && !Set.of("ANY", "ALL", "*").contains(value);
                    case DRINK -> value.equals("WATER_BOTTLE");
                    case DIE ->
                            Set.of(
                                            "DROWNING",
                                            "VOID",
                                            "FREEZE",
                                            "MAGIC",
                                            "FIREWORK",
                                            "TNT_MINECART",
                                            "ANVIL",
                                            "FALLING_STALACTITE",
                                            "CACTUS",
                                            "BERRY_BUSH",
                                            "BEE",
                                            "IRON_GOLEM",
                                            "POLAR_BEAR",
                                            "TRIDENT",
                                            "WARDEN")
                                    .contains(value);
                    case USE -> value.equals("COMPOSTER");
                    case PLACE -> value.equals("PAINTING") || value.equals("HANGING_SIGN");
                    case NAME ->
                            Set.of("SHEEP_JEB", "IRON_GOLEM_DINNERBONE", "GHAST_DINNERBONE")
                                    .contains(value);
                    case ENRAGE -> value.equals("ENDERMAN") || value.equals("ZOMBIFIED_PIGLIN");
                    case WEAR ->
                            Set.of("LEATHER", "COPPER", "CHAIN", "IRON", "GOLDEN", "DIAMOND")
                                    .contains(value);
                    case WEAR_DURATION -> value.equals("CARVED_PUMPKIN");
                    case WEAR_DYED -> value.isEmpty() && count <= 4;
                    case REACH_LEVEL -> Integer.parseInt(value) > 0;
                    case REACH -> Set.of("BEDROCK", "HEIGHT_LIMIT", "NETHER_ROOF").contains(value);
                    case KILL_FAMILY -> value.equals("UNDEAD") || value.equals("ARTHROPOD");
                    case KILL_UNIQUE -> value.equals("HOSTILE");
                    case UNIQUE_COLLECT, EAT_ALL, VISIT_BIOMES -> distinctMembers >= count;
                    case ALL_COLLECT -> distinctMembers > 0;
                    default -> value.isEmpty();
                };
        if (!supported)
            throw new IllegalArgumentException(
                    "Unsupported Bingo event objective: " + key + ":" + param + ":" + count);
    }
}

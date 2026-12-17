package ink.ziip.championshipscore.games.riptiderush.course;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A map-owned pool entry with a concrete mechanic variant. */
public record RiptideLevelTemplate(
        String id,
        String name,
        RiptideLevelType type,
        String variant,
        boolean enabled,
        int weight,
        int maxUses,
        int difficulty,
        RiptideBlueprint blueprint) {
    public RiptideLevelTemplate(
            String id,
            String name,
            RiptideLevelType type,
            String variant,
            boolean enabled,
            int weight,
            int maxUses,
            int difficulty) {
        this(id, name, type, variant, enabled, weight, maxUses, difficulty, null);
    }

    public RiptideLevelTemplate withBlueprint(RiptideBlueprint value) {
        return new RiptideLevelTemplate(
                id, name, type, variant, enabled, weight, maxUses, difficulty, value);
    }

    public String designKey(String resolvedVariant) {
        return blueprint == null
                ? resolvedVariant
                : type == RiptideLevelType.PASS ? blueprint.schematic() : id;
    }

    public String usageKey() {
        return type == RiptideLevelType.PASS ? "wall:" + designKey(variant) : id;
    }

    public RiptideLevelTemplate {
        if (id == null || !id.matches("[a-z0-9_-]{1,48}"))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.level-template.text-1"));
        if (name == null
                || name.isBlank()
                || name.length() > 32
                || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.level-template.text-2"));
        if (type == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.level-template.text-3"));
        if (type == RiptideLevelType.RHYTHM && blueprint != null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.level-template.text-4"));
        variant = variant == null ? "AUTO" : variant.toUpperCase(Locale.ROOT);
        if (type == RiptideLevelType.PASS && blueprint != null) variant = "CUSTOM";
        if (type == RiptideLevelType.PASS
                && variant.equals("CUSTOM")
                && blueprint == null
                && enabled)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.level-template.text-5"));
        if (!(type == RiptideLevelType.PASS && variant.equals("CUSTOM"))
                && !variants(type).contains(variant))
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.text-6", name, variant));
        if (type == RiptideLevelType.PASS) maxUses = 1;
        if (weight < 1
                || weight > 100
                || maxUses < 1
                || maxUses > 64
                || difficulty < 1
                || difficulty > 3)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.level-template.text-7", name));
    }

    public static List<String> variants(RiptideLevelType type) {
        return switch (type) {
            case PASS -> List.of("AUTO", "GAP", "JUMP", "WEAVE");
            case MATH ->
                    List.of(
                            "AUTO",
                            "ADD",
                            "SUBTRACT",
                            "MULTIPLY",
                            "DOUBLE",
                            "OBSERVE_COUNT",
                            "OBSERVE_ORDER",
                            "OBSERVE_EXTREME",
                            "OBSERVE_PARITY",
                            "OBSERVE_UNIQUE");
            case COLOR_FLOOR ->
                    List.of(
                            "AUTO",
                            "COPPER",
                            "WOOD",
                            "TERRACOTTA",
                            "STONE",
                            "ORE",
                            "LOG",
                            "NETHER");
            case DODGE -> List.of("AUTO", "ZOMBIE", "HUSK", "SKELETON", "SPIDER", "CREEPER");
            case RHYTHM ->
                    List.of(
                            "AUTO",
                            "SHUTTER",
                            "ALTERNATING",
                            "DOUBLE_BEAT",
                            "CENTER_SIDES",
                            "SWEEP",
                            "IN_OUT",
                            "CROSS_BEAT",
                            "HORIZONTAL_WINDOW",
                            "VERTICAL_WINDOW",
                            "WINDOW_SHUTTER",
                            "STAGGERED_WINDOWS",
                            "TRIPLE_PULSE",
                            "LEFT_RIGHT_CENTER",
                            "EDGE_SWAP",
                            "PINBALL",
                            "SNAKE",
                            "CENTER_PULSE",
                            "EDGE_PULSE",
                            "FOLD",
                            "SPLIT_MERGE",
                            "REST_ACCENT",
                            "MIRROR_CHASE",
                            "DIAGONAL",
                            "DOUBLE_WINDOW",
                            "BACKBEAT",
                            "QUICK_TURN",
                            "TWIN_ORBIT",
                            "CENTER_RELEASE",
                            "EDGE_RELAY",
                            "THREE_LANES",
                            "SPLIT_HOLD",
                            "TRAVEL_PAUSE",
                            "NARROW_WIDE",
                            "CHECKER_PULSE",
                            "SIDE_LOCK",
                            "CENTER_ECHO",
                            "LIGHTHOUSE_BEAM",
                            "TIDE_FAN",
                            "LOCK_CHAMBER",
                            "PILOT_LIGHTS",
                            "FERRY_CROSSING",
                            "REEF_CHANNEL",
                            "BUOY_TRIANGLE",
                            "FLOOD_TIDE",
                            "HARBOR_BELL",
                            "RIVER_BRAID");
        };
    }

    public static String variantName(String variant) {
        return switch (variant) {
            case "AUTO" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-1");
            case "CUSTOM" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-2");
            case "GAP" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-3");
            case "JUMP" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-4");
            case "WEAVE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-5");
            case "ADD" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-6");
            case "SUBTRACT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-7");
            case "MULTIPLY" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-8");
            case "DOUBLE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-9");
            case "OBSERVE_COUNT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-10");
            case "OBSERVE_ORDER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-11");
            case "OBSERVE_EXTREME" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-12");
            case "OBSERVE_PARITY" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-13");
            case "OBSERVE_UNIQUE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-14");
            case "SHUTTER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-15");
            case "ALTERNATING" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-16");
            case "DOUBLE_BEAT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-17");
            case "CENTER_SIDES" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-18");
            case "SWEEP" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-19");
            case "IN_OUT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-20");
            case "CROSS_BEAT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-21");
            case "HORIZONTAL_WINDOW" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-22");
            case "VERTICAL_WINDOW" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-23");
            case "WINDOW_SHUTTER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-24");
            case "STAGGERED_WINDOWS" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-25");
            case "TRIPLE_PULSE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-26");
            case "LEFT_RIGHT_CENTER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-27");
            case "EDGE_SWAP" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-28");
            case "PINBALL" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-29");
            case "SNAKE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-30");
            case "CENTER_PULSE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-31");
            case "EDGE_PULSE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-32");
            case "FOLD" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-33");
            case "SPLIT_MERGE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-34");
            case "REST_ACCENT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-35");
            case "MIRROR_CHASE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-36");
            case "DIAGONAL" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-37");
            case "DOUBLE_WINDOW" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-38");
            case "BACKBEAT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-39");
            case "QUICK_TURN" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-40");
            case "ORE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-41");
            case "LOG" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-42");
            case "NETHER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-43");
            case "COPPER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-44");
            case "WOOD" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-45");
            case "TERRACOTTA" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-46");
            case "STONE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-47");
            case "ZOMBIE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-48");
            case "HUSK" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-49");
            case "SKELETON" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-50");
            case "SPIDER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-51");
            case "CREEPER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-52");
            case "TWIN_ORBIT" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-53");
            case "CENTER_RELEASE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-54");
            case "EDGE_RELAY" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-55");
            case "THREE_LANES" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-56");
            case "SPLIT_HOLD" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-57");
            case "TRAVEL_PAUSE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-58");
            case "NARROW_WIDE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-59");
            case "CHECKER_PULSE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-60");
            case "SIDE_LOCK" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-61");
            case "CENTER_ECHO" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-62");
            case "LIGHTHOUSE_BEAM" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-63");
            case "TIDE_FAN" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-64");
            case "LOCK_CHAMBER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-65");
            case "PILOT_LIGHTS" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-66");
            case "FERRY_CROSSING" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-67");
            case "REEF_CHANNEL" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-68");
            case "BUOY_TRIANGLE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-69");
            case "FLOOD_TIDE" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-70");
            case "HARBOR_BELL" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-71");
            case "RIVER_BRAID" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.level-template.variant-name-72");
            default -> variant;
        };
    }

    public static RiptideLevelTemplate create(String id, RiptideLevelType type) {
        return new RiptideLevelTemplate(id, type.displayName(), type, "AUTO", true, 10, 64, 1);
    }

    public Map<String, Object> serialize() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("name", name);
        row.put("type", type.name());
        row.put("variant", variant);
        row.put("enabled", enabled);
        row.put("weight", weight);
        if (type != RiptideLevelType.PASS) row.put("max-uses", maxUses);
        row.put("difficulty", difficulty);
        if (blueprint != null) row.put("building", blueprint.serialize());
        return row;
    }

    public static RiptideLevelTemplate parse(Map<?, ?> row) {
        return new RiptideLevelTemplate(
                string(row, "id", ""),
                string(
                        row,
                        "name",
                        MessageConfig.codeText("studio.games.RiptideRush.level-template.parse-1")),
                RiptideLevelType.parse(string(row, "type", "")),
                string(row, "variant", "AUTO"),
                Boolean.parseBoolean(string(row, "enabled", "true")),
                integer(row, "weight", 10),
                integer(row, "max-uses", 64),
                integer(row, "difficulty", 1),
                row.get("building") instanceof Map<?, ?> building
                        ? RiptideBlueprint.parse(building)
                        : null);
    }

    private static String string(Map<?, ?> row, String key, String fallback) {
        Object value = row.get(key);
        return value == null ? fallback : value.toString();
    }

    private static int integer(Map<?, ?> row, String key, int fallback) {
        return Integer.parseInt(string(row, key, Integer.toString(fallback)));
    }
}

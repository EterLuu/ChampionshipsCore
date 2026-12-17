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
                    MessageConfig.codeText("studio.games.RiptideRush.variant.invalid-id"));
        if (name == null
                || name.isBlank()
                || name.length() > 32
                || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.variant.invalid-name"));
        if (type == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.variant.missing-type"));
        if (type == RiptideLevelType.RHYTHM && blueprint != null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.variant.rhythm-snapshot-unsupported"));
        variant = variant == null ? "AUTO" : variant.toUpperCase(Locale.ROOT);
        if (type == RiptideLevelType.PASS && blueprint != null) variant = "CUSTOM";
        if (type == RiptideLevelType.PASS
                && variant.equals("CUSTOM")
                && blueprint == null
                && enabled)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.games.RiptideRush.variant.building-required"));
        if (!(type == RiptideLevelType.PASS && variant.equals("CUSTOM"))
                && !variants(type).contains(variant))
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.variant.invalid-choice", name, variant));
        if (type == RiptideLevelType.PASS) maxUses = 1;
        if (weight < 1
                || weight > 100
                || maxUses < 1
                || maxUses > 64
                || difficulty < 1
                || difficulty > 3)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.variant.invalid-settings", name));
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
            case "AUTO" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.random");
            case "CUSTOM" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.custom-building");
            case "GAP" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.offset-gap");
            case "JUMP" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.jump");
            case "WEAVE" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.weave");
            case "ADD" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.addition");
            case "SUBTRACT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.subtraction");
            case "MULTIPLY" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.multiplication");
            case "DOUBLE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.double-gate");
            case "OBSERVE_COUNT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.observe-count");
            case "OBSERVE_ORDER" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.observe-order");
            case "OBSERVE_EXTREME" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.observe-extreme");
            case "OBSERVE_PARITY" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.observe-parity");
            case "OBSERVE_UNIQUE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.observe-unique");
            case "SHUTTER" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.shutter");
            case "ALTERNATING" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.alternating");
            case "DOUBLE_BEAT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.double-beat");
            case "CENTER_SIDES" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.center-sides");
            case "SWEEP" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.sweep");
            case "IN_OUT" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.in-out");
            case "CROSS_BEAT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.cross-beat");
            case "HORIZONTAL_WINDOW" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.variant-name.horizontal-window");
            case "VERTICAL_WINDOW" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.vertical-window");
            case "WINDOW_SHUTTER" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.window-shutter");
            case "STAGGERED_WINDOWS" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.variant-name.staggered-windows");
            case "TRIPLE_PULSE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.triple-pulse");
            case "LEFT_RIGHT_CENTER" ->
                    MessageConfig.codeText(
                            "studio.games.RiptideRush.variant-name.left-right-center");
            case "EDGE_SWAP" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.edge-swap");
            case "PINBALL" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.pinball");
            case "SNAKE" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.snake");
            case "CENTER_PULSE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.center-pulse");
            case "EDGE_PULSE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.edge-pulse");
            case "FOLD" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.fold");
            case "SPLIT_MERGE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.split-merge");
            case "REST_ACCENT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.rest-accent");
            case "MIRROR_CHASE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.mirror-chase");
            case "DIAGONAL" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.diagonal");
            case "DOUBLE_WINDOW" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.double-window");
            case "BACKBEAT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.backbeat");
            case "QUICK_TURN" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.quick-turn");
            case "ORE" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.ore");
            case "LOG" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.log");
            case "NETHER" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.nether");
            case "COPPER" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.copper");
            case "WOOD" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.planks");
            case "TERRACOTTA" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.terracotta");
            case "STONE" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.stone");
            case "ZOMBIE" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.zombie");
            case "HUSK" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.husk");
            case "SKELETON" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.skeleton");
            case "SPIDER" -> MessageConfig.codeText("studio.games.RiptideRush.variant-name.spider");
            case "CREEPER" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.creeper");
            case "TWIN_ORBIT" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.twin-orbit");
            case "CENTER_RELEASE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.center-release");
            case "EDGE_RELAY" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.edge-relay");
            case "THREE_LANES" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.three-lanes");
            case "SPLIT_HOLD" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.split-hold");
            case "TRAVEL_PAUSE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.travel-pause");
            case "NARROW_WIDE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.narrow-wide");
            case "CHECKER_PULSE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.checker-pulse");
            case "SIDE_LOCK" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.side-lock");
            case "CENTER_ECHO" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.center-echo");
            case "LIGHTHOUSE_BEAM" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.lighthouse-beam");
            case "TIDE_FAN" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.tide-fan");
            case "LOCK_CHAMBER" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.lock-chamber");
            case "PILOT_LIGHTS" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.pilot-lights");
            case "FERRY_CROSSING" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.ferry-crossing");
            case "REEF_CHANNEL" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.reef-channel");
            case "BUOY_TRIANGLE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.buoy-triangle");
            case "FLOOD_TIDE" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.flood-tide");
            case "HARBOR_BELL" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.harbor-bell");
            case "RIVER_BRAID" ->
                    MessageConfig.codeText("studio.games.RiptideRush.variant-name.river-braid");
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
                        MessageConfig.codeText("studio.games.RiptideRush.variant.unnamed")),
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

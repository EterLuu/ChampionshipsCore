package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoAdvancementBaselines;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoEventObjectiveEvaluator;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoEventObjectiveRule;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoItemCounts;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoObjectiveProgressTracker;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoStatistics;
import ink.ziip.championshipscore.protocol.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.BingoTaskSpec;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Statistic;
import org.bukkit.advancement.Advancement;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;

/** Manifest task compiler and Folia-safe per-player objective observer. */
final class WorkerObjectives {
    private final List<EventObjective> signals;
    private final List<EventObjective> pollingEvents;
    private final List<Advancement> advancementTargets;
    private final List<Objective> pollingObjectives;
    private final Map<String, List<Integer>> advancementCells;
    private final BingoAdvancementBaselines advancements;
    private final BingoStatistics statistics;
    private final BingoObjectiveProgressTracker eventProgress;
    private final List<BingoTaskSpec> tasks;

    WorkerObjectives(List<BingoTaskSpec> specs) {
        this(specs, new BingoObjectiveProgressTracker(), new BingoAdvancementBaselines());
    }

    private WorkerObjectives(
            List<BingoTaskSpec> specs,
            BingoObjectiveProgressTracker eventProgress,
            BingoAdvancementBaselines advancements) {
        this.advancements = advancements;
        this.tasks = List.copyOf(specs);
        this.eventProgress = eventProgress;
        var signals = new ArrayList<EventObjective>();
        var polling = new ArrayList<Objective>();
        var events = new ArrayList<EventObjective>();
        var advancementsToPrepare = new ArrayList<Advancement>();
        Map<String, List<Integer>> cellsByAdvancement = new HashMap<>();
        var counters = new ArrayList<BingoStatistics.Target>();
        for (var spec : tasks) {
            BingoContentCatalog.worker().requireSupported(spec);
            var objective = parse(spec);
            switch (objective) {
                case AdvancementObjective advancement -> {
                    advancementsToPrepare.add(advancement.advancement());
                    cellsByAdvancement
                            .computeIfAbsent(advancement.key(), ignored -> new ArrayList<>())
                            .add(advancement.cellIndex());
                }
                case EventObjective event -> {
                    if (event.rule().trigger().pollable()) {
                        events.add(event);
                        polling.add(event);
                    } else {
                        signals.add(event);
                    }
                }
                case StatisticObjective statistic -> {
                    counters.add(statistic.target());
                    polling.add(statistic);
                }
                case ItemObjective item -> polling.add(item);
            }
        }
        this.signals = List.copyOf(signals);
        pollingEvents = List.copyOf(events);
        pollingObjectives = List.copyOf(polling);
        advancementTargets = List.copyOf(advancementsToPrepare);
        cellsByAdvancement.replaceAll((ignored, cells) -> List.copyOf(cells));
        this.advancementCells = Map.copyOf(cellsByAdvancement);
        statistics = new BingoStatistics(counters);
    }

    List<BingoTaskSpec> tasks() {
        return tasks;
    }

    // Event counters belong to the match. Statistic baselines and travel belong to the layout.
    WorkerObjectives nextLayout(List<BingoTaskSpec> specs) {
        var next = new WorkerObjectives(specs, eventProgress, advancements);
        eventProgress.pauseElapsed();
        return next;
    }

    void pauseElapsed(UUID playerId) {
        eventProgress.pauseElapsed(playerId);
    }

    void captureBaselines(Player player) {
        if (statistics.prepared(player.getUniqueId())) return;
        advancements.prepare(player, advancementTargets);
        statistics.prepare(player);
    }

    void recordAdvancement(Player player, Advancement advancement) {
        eventProgress.recordAdvancement(player.getUniqueId(), advancement);
    }

    List<Integer> matching(Player player, IntPredicate eligibleCell) {
        captureBaselines(player);
        return matching(player, eligibleCell, pollingObjectives);
    }

    List<Integer> matchingEvents(Player player, IntPredicate eligibleCell) {
        return matching(player, eligibleCell, pollingEvents);
    }

    private List<Integer> matching(
            Player player, IntPredicate eligibleCell, List<? extends Objective> candidates) {
        if (candidates.isEmpty()) return List.of();
        List<Integer> matches = new ArrayList<>();
        BingoItemCounts items = null;
        for (Objective objective : candidates) {
            if (!eligibleCell.test(objective.cellIndex())) continue;
            boolean matched;
            if (objective instanceof ItemObjective item) {
                if (items == null) items = new BingoItemCounts(player);
                matched = item.matches(items);
            } else if (objective instanceof StatisticObjective statistic) {
                matched = statistics.matches(player, statistic.target());
            } else if (objective instanceof EventObjective event)
                matched = BingoEventObjectiveEvaluator.matches(player, event.rule(), eventProgress);
            else continue;
            if (matched) {
                matches.add(objective.cellIndex());
            }
        }
        return matches;
    }

    List<Integer> matchingAdvancement(Advancement advancement) {
        return advancementCells.getOrDefault(advancement.key().asString(), List.of());
    }

    List<Integer> matchingAdvancement(Advancement advancement, IntPredicate eligibleCell) {
        return matchingAdvancement(advancement).stream().filter(eligibleCell::test).toList();
    }

    List<Integer> matchingEventSignal(String trigger, String param, IntPredicate eligibleCell) {
        if (signals.isEmpty()) return List.of();
        var matches = new ArrayList<Integer>();
        for (var event : signals) {
            if (event.rule().matchesSignal(trigger, param) && eligibleCell.test(event.cellIndex()))
                matches.add(event.cellIndex());
        }
        return matches;
    }

    void recordDistinct(Player player, String bucket, String value) {
        eventProgress.recordDistinct(player.getUniqueId(), bucket, value);
    }

    void recordCount(Player player, String bucket) {
        eventProgress.increment(player.getUniqueId(), bucket);
    }

    List<Integer> riding(
            Player player,
            Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source,
            IntPredicate eligibleCell) {
        return statistics.riding(player, statistic, centimeters, source, eligibleCell);
    }

    private static Objective parse(BingoTaskSpec spec) {
        Map<String, String> attributes = spec.attributes();
        return switch (spec.taskType().toLowerCase(Locale.ROOT)) {
            case "item" ->
                    new ItemObjective(
                            spec.cellIndex(),
                            Set.of(material(attributes, "material")),
                            integer(attributes, "count", 1),
                            null,
                            MatchMode.SINGLE);
            case "potion" ->
                    new ItemObjective(
                            spec.cellIndex(),
                            Set.of(material(attributes, "material")),
                            integer(attributes, "count", 1),
                            required(attributes, "effect").toLowerCase(Locale.ROOT),
                            MatchMode.SINGLE);
            case "item_set" ->
                    new ItemObjective(
                            spec.cellIndex(),
                            materials(attributes),
                            integer(attributes, "count", 1),
                            null,
                            MatchMode.SINGLE);
            case "all_of" ->
                    new ItemObjective(
                            spec.cellIndex(),
                            materials(attributes),
                            integer(attributes, "count", 1),
                            null,
                            MatchMode.ALL);
            case "event" -> event(spec);
            case "advancement" -> advancement(spec.cellIndex(), required(attributes, "key"));
            case "statistic" -> statistic(spec);
            default ->
                    throw new IllegalArgumentException(
                            "Unsupported Bingo task type "
                                    + spec.taskType()
                                    + " at cell "
                                    + spec.cellIndex());
        };
    }

    private static EventObjective event(BingoTaskSpec spec) {
        Map<String, String> attributes = spec.attributes();
        String trigger = required(attributes, "trigger").toLowerCase(Locale.ROOT);
        String param = attributes.getOrDefault("param", "");
        int count = integer(attributes, "count", 1);
        Set<Material> members = optionalMaterials(attributes.get("members"));
        Set<String> biomeKeys = new java.util.HashSet<>();
        for (String subject : attributes.getOrDefault("subjects", "").split(",")) {
            if (subject.startsWith("BIOME="))
                biomeKeys.add(subject.substring("BIOME=".length()).toLowerCase(Locale.ROOT));
        }
        return new EventObjective(
                spec.cellIndex(),
                BingoEventObjectiveRule.compile(trigger, param, count, members, biomeKeys));
    }

    private static StatisticObjective statistic(BingoTaskSpec spec) {
        Map<String, String> attributes = spec.attributes();
        Statistic statistic;
        try {
            statistic = Statistic.valueOf(required(attributes, "statistic"));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException(
                    "Unknown statistic at cell " + spec.cellIndex(), invalid);
        }
        Material material = optionalMaterial(attributes.get("material"));
        EntityType entity = null;
        String entityName = attributes.get("entity");
        if (entityName != null && !entityName.isBlank()) {
            try {
                entity = EntityType.valueOf(entityName);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException(
                        "Unknown statistic entity " + entityName, invalid);
            }
        }
        return new StatisticObjective(
                new BingoStatistics.Target(
                        spec.cellIndex(),
                        statistic,
                        material,
                        entity,
                        integer(attributes, "target", integer(attributes, "count", 1))));
    }

    private static AdvancementObjective advancement(int cellIndex, String rawKey) {
        NamespacedKey key = NamespacedKey.fromString(rawKey);
        Advancement advancement = key == null ? null : org.bukkit.Bukkit.getAdvancement(key);
        if (advancement == null) {
            throw new IllegalArgumentException(
                    "Unknown advancement " + rawKey + " at cell " + cellIndex);
        }
        return new AdvancementObjective(cellIndex, advancement.key().asString(), advancement);
    }

    private static Set<Material> materials(Map<String, String> attributes) {
        String raw = required(attributes, "materials");
        EnumSet<Material> materials = EnumSet.noneOf(Material.class);
        for (String name : raw.split(",")) materials.add(parseMaterial(name.trim()));
        if (materials.isEmpty())
            throw new IllegalArgumentException("item_set materials must not be empty");
        return Set.copyOf(materials);
    }

    private static Set<Material> optionalMaterials(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        EnumSet<Material> materials = EnumSet.noneOf(Material.class);
        for (String name : raw.split(",")) materials.add(parseMaterial(name.trim()));
        return Set.copyOf(materials);
    }

    private static Material material(Map<String, String> attributes, String key) {
        return parseMaterial(required(attributes, key));
    }

    private static Material optionalMaterial(String value) {
        return value == null || value.isBlank() ? null : parseMaterial(value);
    }

    private static Material parseMaterial(String name) {
        String normalized = name.toUpperCase(Locale.ROOT).replace("MINECRAFT:", "");
        Material material = Material.matchMaterial(normalized);
        if (material == null) throw new IllegalArgumentException("Unknown material " + name);
        return material;
    }

    private static int integer(Map<String, String> attributes, String key, int fallback) {
        String value = attributes.get(key);
        if (value == null || value.isBlank()) return fallback;
        try {
            int parsed = Integer.parseInt(value);
            if (parsed < 1) throw new IllegalArgumentException(key + " must be positive");
            return parsed;
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Invalid integer attribute " + key, invalid);
        }
    }

    private static String required(Map<String, String> attributes, String key) {
        String value = attributes.get(key);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Missing task attribute " + key);
        return value;
    }

    private sealed interface Objective
            permits ItemObjective, AdvancementObjective, StatisticObjective, EventObjective {
        int cellIndex();
    }

    private enum MatchMode {
        SINGLE,
        ALL
    }

    private record ItemObjective(
            int cellIndex, Set<Material> materials, int count, String potionEffect, MatchMode mode)
            implements Objective {
        boolean matches(BingoItemCounts items) {
            if (potionEffect != null)
                return items.hasPotion(materials.iterator().next(), potionEffect, count);
            return mode == MatchMode.ALL
                    ? items.hasAll(materials, count)
                    : items.hasAny(materials, count);
        }
    }

    private record EventObjective(int cellIndex, BingoEventObjectiveRule rule)
            implements Objective {}

    private record AdvancementObjective(int cellIndex, String key, Advancement advancement)
            implements Objective {}

    private record StatisticObjective(BingoStatistics.Target target) implements Objective {
        @Override
        public int cellIndex() {
            return target.cell();
        }
    }
}

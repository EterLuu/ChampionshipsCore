package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoAdvancementBaselines;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoEventObjectiveRule;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoObjectiveMatcher;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoObjectiveMatcher.*;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoObjectiveProgressTracker;
import ink.ziip.championshipscore.platform.bukkit.bingo.objective.BingoStatistics;
import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.BingoMilestones;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.protocol.bingo.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;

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
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/** Manifest task compiler and Folia-safe per-player objective observer. */
public final class WorkerObjectives {
    private final BingoMilestones milestones = new BingoMilestones();
    private final List<Event> signals;
    private final List<Event> pollingEvents;
    private final List<Advancement> advancementTargets;
    private final List<Cell> pollingObjectives;
    private final Map<String, List<Integer>> advancementCells;
    private final BingoAdvancementBaselines advancements;
    private final BingoStatistics statistics;
    private final BingoObjectiveProgressTracker eventProgress;
    private final List<BingoTaskSpec> tasks;

    public WorkerObjectives(List<BingoTaskSpec> specs) {
        this(specs, new BingoObjectiveProgressTracker(), new BingoAdvancementBaselines());
    }

    private WorkerObjectives(
            List<BingoTaskSpec> specs,
            BingoObjectiveProgressTracker eventProgress,
            BingoAdvancementBaselines advancements) {
        this.advancements = advancements;
        this.tasks = List.copyOf(specs);
        this.eventProgress = eventProgress;
        var signals = new ArrayList<Event>();
        var polling = new ArrayList<Cell>();
        var events = new ArrayList<Event>();
        var advancementsToPrepare = new ArrayList<Advancement>();
        Map<String, List<Integer>> cellsByAdvancement = new HashMap<>();
        var counters = new ArrayList<BingoStatistics.Target>();
        for (var spec : tasks) {
            BingoContentCatalog.worker().requireSupported(spec);
            var objective = parse(spec);
            switch (objective) {
                case AdvancementCell advancement -> {
                    advancementsToPrepare.add(advancement.advancement());
                    cellsByAdvancement
                            .computeIfAbsent(advancement.key(), ignored -> new ArrayList<>())
                            .add(advancement.cellIndex());
                }
                case Event event -> {
                    if (event.rule().trigger().pollable()) {
                        events.add(event);
                        polling.add(event);
                    } else {
                        signals.add(event);
                    }
                }
                case Counter statistic -> {
                    counters.add(statistic.target());
                    polling.add(statistic);
                }
                case Item item -> polling.add(item);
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
    public WorkerObjectives nextLayout(List<BingoTaskSpec> specs) {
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
        return matching(player, eligibleCell, ignored -> {});
    }

    List<Integer> matching(
            Player player, IntPredicate eligibleCell, Consumer<BingoMilestones.Step> send) {
        captureBaselines(player);
        return matching(player, eligibleCell, pollingObjectives, send);
    }

    List<Integer> matchingEvents(Player player, IntPredicate eligibleCell) {
        return matchingEvents(player, eligibleCell, ignored -> {});
    }

    List<Integer> matchingEvents(
            Player player, IntPredicate eligibleCell, Consumer<BingoMilestones.Step> send) {
        return matching(player, eligibleCell, pollingEvents, send);
    }

    private List<Integer> matching(
            Player player,
            IntPredicate eligibleCell,
            List<? extends Cell> candidates,
            Consumer<BingoMilestones.Step> send) {
        return BingoObjectiveMatcher.matching(
                player,
                eligibleCell,
                candidates,
                statistics,
                eventProgress,
                milestones.observe(player.getUniqueId(), send));
    }

    List<Integer> matchingAdvancement(Advancement advancement) {
        return advancementCells.getOrDefault(advancement.key().asString(), List.of());
    }

    List<Integer> matchingAdvancement(Advancement advancement, IntPredicate eligibleCell) {
        return matchingAdvancement(advancement).stream().filter(eligibleCell::test).toList();
    }

    List<Integer> matchingEventSignal(String trigger, String param, IntPredicate eligibleCell) {
        return BingoObjectiveMatcher.signals(signals, trigger, param, eligibleCell);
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

    private static Cell parse(BingoTaskSpec spec) {
        Map<String, String> attributes = spec.attributes();
        return switch (spec.taskType().toLowerCase(Locale.ROOT)) {
            case "item" ->
                    new Item(
                            spec.cellIndex(),
                            Set.of(material(attributes, "material")),
                            integer(attributes, "count", 1),
                            null,
                            false);
            case "potion" ->
                    new Item(
                            spec.cellIndex(),
                            Set.of(material(attributes, "material")),
                            integer(attributes, "count", 1),
                            required(attributes, "effect").toLowerCase(Locale.ROOT),
                            false);
            case "item_set" ->
                    new Item(
                            spec.cellIndex(),
                            materials(attributes),
                            integer(attributes, "count", 1),
                            null,
                            false);
            case "all_of" ->
                    new Item(
                            spec.cellIndex(),
                            materials(attributes),
                            integer(attributes, "count", 1),
                            null,
                            true);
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

    private static Event event(BingoTaskSpec spec) {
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
        return new Event(
                spec.cellIndex(),
                BingoEventObjectiveRule.compile(trigger, param, count, members, biomeKeys));
    }

    private static Counter statistic(BingoTaskSpec spec) {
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
        return new Counter(
                new BingoStatistics.Target(
                        spec.cellIndex(),
                        statistic,
                        material,
                        entity,
                        integer(attributes, "target", integer(attributes, "count", 1))));
    }

    private static AdvancementCell advancement(int cellIndex, String rawKey) {
        NamespacedKey key = NamespacedKey.fromString(rawKey);
        Advancement advancement = key == null ? null : org.bukkit.Bukkit.getAdvancement(key);
        if (advancement == null) {
            throw new IllegalArgumentException(
                    "Unknown advancement " + rawKey + " at cell " + cellIndex);
        }
        return new AdvancementCell(cellIndex, advancement.key().asString(), advancement);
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
}

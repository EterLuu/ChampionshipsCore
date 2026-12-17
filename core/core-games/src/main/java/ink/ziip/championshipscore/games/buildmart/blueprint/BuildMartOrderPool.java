package ink.ziip.championshipscore.games.buildmart.blueprint;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;

import lombok.Getter;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Normal blueprints are also eligible for the golden pool at the configured source rating. */
public class BuildMartOrderPool {
    /** Configured difficulty used as the source pool for golden orders. */
    private final GamesConfigSnapshot.BuildMart settings;

    public BuildMartOrderPool() {
        this(GamesConfig.defaults().buildMart());
    }

    private BuildMartOrderPool(GamesConfigSnapshot.BuildMart settings) {
        this.settings = settings;
    }

    public static final int MAX_NORMAL_STARS = 5;

    @Getter private final List<BuildMartBlueprint> normal = new ArrayList<>();
    @Getter private final List<BuildMartBlueprint> golden = new ArrayList<>();

    /** Every unique structurally loadable file, including ratings outside the playable 1-5 pool. */
    @Getter private final List<BuildMartBlueprint> all = new ArrayList<>();

    private final Map<String, BuildMartBlueprint> byId = new HashMap<>();

    /**
     * Scans the shared blueprint directory for {@code *.yml} blueprints and sorts them into the two
     * pools.
     */
    public static BuildMartOrderPool load(RuntimePlugin plugin) {
        File blueprintsDir = plugin.paths().buildMartBlueprintsDir().toFile();
        BuildMartOrderPool pool = new BuildMartOrderPool(GamesConfig.settings(plugin).buildMart());
        File[] files =
                blueprintsDir.listFiles(
                        (d, n) ->
                                n.toLowerCase().endsWith(".yml")
                                        || (n.endsWith(".ccbp")
                                                && !new File(
                                                                d,
                                                                n.substring(0, n.length() - 5)
                                                                        + ".yml")
                                                        .exists()));
        if (files != null) {
            for (File file : files) {
                BuildMartBlueprint blueprint = BuildMartBlueprint.load(plugin, file);
                if (blueprint == null) continue;
                if (pool.byId.containsKey(blueprint.getId())) {
                    plugin.getLogger()
                            .warning(
                                    LogText.formatModuleLog(
                                            "BuildMart",
                                            MessageConfig.logText(
                                                    "logs.games.BuildMart.order-pool.blueprint-tag"),
                                            MessageConfig.logText(
                                                    "logs.games.BuildMart.order-pool.duplicate-blueprint",
                                                    blueprint.getId(),
                                                    file.getName())));
                    continue;
                }
                int stars = blueprint.getStars();
                pool.add(blueprint);
                if (!isNormalRating(stars)) {
                    plugin.getLogger()
                            .warning(
                                    LogText.formatModuleLog(
                                            "BuildMart",
                                            MessageConfig.logText(
                                                    "logs.games.BuildMart.order-pool.blueprint-tag"),
                                            MessageConfig.logText(
                                                    "logs.games.BuildMart.order-pool.invalid-stars",
                                                    blueprint.getId(),
                                                    stars)));
                }
            }
        }
        plugin.getLogger()
                .info(
                        LogText.formatModuleLog(
                                "BuildMart",
                                MessageConfig.logText(
                                        "logs.games.BuildMart.order-pool.blueprint-tag"),
                                MessageConfig.logText(
                                        "logs.games.BuildMart.order-pool.summary",
                                        pool.normal.size(),
                                        pool.golden.size())));
        return pool;
    }

    public boolean isEmpty() {
        return normal.isEmpty();
    }

    public BuildMartBlueprint byId(String id) {
        return byId.get(id);
    }

    /**
     * Publish one already parsed submission without rescanning files or mutating an active pool.
     */
    public BuildMartOrderPool withBlueprint(BuildMartBlueprint blueprint) {
        BuildMartOrderPool updated = new BuildMartOrderPool(settings);
        for (BuildMartBlueprint existing : all) {
            if (!existing.getId().equals(blueprint.getId())) updated.add(existing);
        }
        updated.add(blueprint);
        return updated;
    }

    private void add(BuildMartBlueprint blueprint) {
        BuildMartBlueprint previous = byId.put(blueprint.getId(), blueprint);
        if (previous != null) {
            all.removeIf(existing -> existing.getId().equals(blueprint.getId()));
            normal.removeIf(existing -> existing.getId().equals(blueprint.getId()));
            golden.removeIf(existing -> existing.getId().equals(blueprint.getId()));
        }
        all.add(blueprint);
        if (!isNormalRating(blueprint.getStars())) return;
        normal.add(blueprint);
        if (blueprint.getStars() == settings.rules().goldenSourceStars()) golden.add(blueprint);
    }

    /**
     * Draws up to {@code count} distinct normal blueprints, weighted toward lower star ratings (a
     * 1-star order is more likely to surface than a 5-star). Returns fewer than {@code count} only
     * when the pool is smaller than that.
     */
    public List<BuildMartBlueprint> drawNormal(int count) {
        return drawNormal(count, Set.of());
    }

    /** Draws distinct normal blueprints while excluding the supplied active blueprint IDs. */
    public List<BuildMartBlueprint> drawNormal(int count, Collection<String> excludedIds) {
        Collection<String> excluded = excludedIds == null ? Set.of() : excludedIds;
        List<BuildMartBlueprint> remaining =
                normal.stream()
                        .filter(blueprint -> !excluded.contains(blueprint.getId()))
                        .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        List<BuildMartBlueprint> picked = new ArrayList<>();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        while (!remaining.isEmpty() && picked.size() < count) {
            int totalWeight = 0;
            for (BuildMartBlueprint b : remaining) totalWeight += weight(b);
            int roll = random.nextInt(totalWeight);
            int cumulative = 0;
            for (int i = 0; i < remaining.size(); i++) {
                cumulative += weight(remaining.get(i));
                if (roll < cumulative) {
                    picked.add(remaining.remove(i));
                    break;
                }
            }
        }
        return picked;
    }

    /** Lower stars → higher weight, so common builds dominate the auto-assignment draws. */
    private int weight(BuildMartBlueprint blueprint) {
        return Math.max(1, settings.scoring().goldenScoreStars() - blueprint.getStars());
    }

    /** A random golden blueprint, or {@code null} when none are configured. */
    public BuildMartBlueprint randomGolden() {
        return randomGolden(Set.of());
    }

    /** Picks a golden blueprint while excluding active normal blueprint IDs. */
    public BuildMartBlueprint randomGolden(Collection<String> excludedIds) {
        Collection<String> excluded = excludedIds == null ? Set.of() : excludedIds;
        List<BuildMartBlueprint> candidates =
                golden.stream().filter(blueprint -> !excluded.contains(blueprint.getId())).toList();
        if (candidates.isEmpty()) return null;
        return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }

    static boolean isNormalRating(int stars) {
        return stars >= 1 && stars <= MAX_NORMAL_STARS;
    }

    static boolean isGoldenSourceRating(int stars) {
        return stars == GamesConfig.defaults().buildMart().rules().goldenSourceStars();
    }
}

package ink.ziip.championshipscore.api.game.bingo.task;

import ink.ziip.championshipscore.api.game.bingo.card.CardSize;
import ink.ziip.championshipscore.api.game.bingo.task.pool.Dimension;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TagFilters;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TaskPool;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TaskPoolEntry;

import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.inventory.CraftingRecipe;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Generates the task list for a card from the resolved {@link TaskPool}, filtered by included task
 * types and disabled dimensions, then sampled with a category-aware difficulty-weighted random
 * selection. Category-aware means each generated card carries at most one task from any given
 * category, so a small family can't crowd out the rest of the tier.
 *
 * <p>Round settings select difficulty weights, dimension/tag limits, seed tasks and colorful
 * sampling while preserving each pool entry's tier and category.
 */
public final class TaskGenerator {
    public record GeneratorSettings(
            long seed,
            Set<TaskData.TaskType> includedTypes,
            CardSize size,
            Set<String> extraExcludedTags,
            Map<String, Integer> extraTagCaps,
            int[] roundDifficultyWeights,
            double netherFraction,
            boolean colorful,
            List<TaskData> seedTasks) {
        public GeneratorSettings(
                long seed,
                Set<TaskData.TaskType> includedTypes,
                CardSize size,
                Set<String> extraExcludedTags,
                Map<String, Integer> extraTagCaps) {
            this(
                    seed,
                    includedTypes,
                    size,
                    extraExcludedTags,
                    extraTagCaps,
                    null,
                    0D,
                    false,
                    List.of());
        }

        public GeneratorSettings withSeed(long next) {
            return new GeneratorSettings(
                    next,
                    includedTypes,
                    size,
                    extraExcludedTags,
                    extraTagCaps,
                    roundDifficultyWeights,
                    netherFraction,
                    colorful,
                    seedTasks);
        }

        public GeneratorSettings {
            includedTypes = Set.copyOf(includedTypes);
            extraExcludedTags =
                    extraExcludedTags == null ? Set.of() : Set.copyOf(extraExcludedTags);
            extraTagCaps = extraTagCaps == null ? Map.of() : Map.copyOf(extraTagCaps);
            roundDifficultyWeights =
                    roundDifficultyWeights == null ? null : roundDifficultyWeights.clone();
            seedTasks = seedTasks == null ? List.of() : List.copyOf(seedTasks);
            netherFraction = Math.clamp(netherFraction, 0D, 1D);
        }
    }

    /**
     * Per-tier selection weights indexed by {@link
     * ink.ziip.championshipscore.api.game.bingo.task.pool.Difficulty#ordinal()}, overriding each
     * tier's built-in weight. A weight of 0 excludes that tier entirely. Null = use the built-in
     * tier weights. Installed once at startup from the bingo config (default {@code [3,5,2,1,0]} =
     * EASY:MEDIUM:ADVANCED:HARD = 3:5:2:1, VERY_HARD excluded).
     */
    private final int[] difficultyWeights;

    private final TagFilters tags;
    private final List<TaskPoolEntry> candidates;
    private final List<Material> genesisItems;
    private final Set<Material> craftable;

    /** Resolve server-owned content once per reload. No card may mutate another card's tasks. */
    public TaskGenerator(
            TaskPool pool,
            TagFilters filters,
            int[] weights,
            Set<Material> craftable,
            Predicate<TaskData> kitFilter) {
        this.craftable = Set.copyOf(craftable);
        this.difficultyWeights = weights == null ? null : weights.clone();
        this.tags = filters.index(pool);
        var items = new java.util.LinkedHashSet<Material>();
        var allowed = new ArrayList<TaskPoolEntry>();
        for (var entry : pool.entries()) {
            var task = entry.task();
            if (tags.isExcluded(task)) continue;
            switch (task) {
                case ItemTask item -> items.add(item.itemType());
                case OneOfTask one -> items.addAll(one.items());
                case AllOfTask all -> items.addAll(all.items());
                default -> {}
            }
            if (!kitFilter.test(task)) allowed.add(entry);
        }
        genesisItems = List.copyOf(items);
        candidates = List.copyOf(allowed);
    }

    public List<Material> genesisItems() {
        return genesisItems;
    }

    public boolean isEmpty() {
        return candidates.isEmpty();
    }

    /**
     * Chance an item-collect task is rerolled into a "craft that item" task (only if it's
     * craftable).
     */
    private static final double CRAFT_CONVERSION_CHANCE = 0.05;

    /**
     * Selection-weight multiplier for {@code one_of} buckets. Each set is its own standalone
     * bucket, so the ~20 sets would otherwise compete as ~20 independent MEDIUM-weight buckets and
     * crowd a card with several "any X" cells. Halving their weight keeps them varied but down to
     * roughly one per card, without mislabeling their difficulty tier (which difficulty-filtered
     * modes rely on).
     */
    private static final double ONE_OF_WEIGHT_FACTOR = 0.5;

    /** Paper scans the entire recipe registry for every getRecipesFor call. Index it once. */
    public static Set<Material> craftingResults() {
        var materials = java.util.EnumSet.noneOf(Material.class);
        var recipes = Bukkit.recipeIterator();
        while (recipes.hasNext()) {
            if (!(recipes.next() instanceof CraftingRecipe recipe)) continue;
            ItemStack result = recipe.getResult();
            if (!result.getType().isItem() || result.getType().isAir()) continue;
            if (result.hasItemMeta()
                    && result.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable damaged
                    && damaged.getDamage() != 0) continue;
            materials.add(result.getType());
        }
        return materials;
    }

    public List<GameTask> generateCardTasks(GeneratorSettings settings) {
        Random rng = settings.seed() == 0 ? new Random() : new Random(settings.seed());

        TagFilters filters = tags.merged(settings.extraExcludedTags(), settings.extraTagCaps());
        int[] weights =
                settings.roundDifficultyWeights() == null
                        ? difficultyWeights
                        : settings.roundDifficultyWeights();
        var entries = new ArrayList<TaskPoolEntry>(candidates.size());
        for (var entry : candidates) {
            if (settings.includedTypes().contains(entry.task().getType())
                    && !filters.isExcluded(entry.task())
                    && weightFor(entry, weights) > 0) entries.add(entry);
        }

        int size = settings.size().fullCardSize;
        var selection = new Selection(filters, rng, weights);
        for (TaskData seed : settings.seedTasks()) {
            if (selection.picked.size() == size) break;
            if (!filters.isExcluded(seed) && selection.available(seed, null))
                selection.add(seed, null);
        }
        if (settings.colorful()) selection.pickColors(entries, size);
        if (settings.netherFraction() > 0D) {
            int target =
                    Math.min(
                            size,
                            selection.picked.size()
                                    + (int) Math.round(size * settings.netherFraction()));
            var byDimension =
                    entries.stream()
                            .collect(
                                    Collectors.partitioningBy(
                                            entry -> entry.task().dimension() == Dimension.NETHER));
            selection.sample(byDimension.get(true), target);
            selection.sample(byDimension.get(false), size);
            if (selection.picked.size() < size) selection.sample(byDimension.get(true), size);
        } else selection.sample(entries, size);

        if (selection.picked.size() != size) {
            throw new IllegalArgumentException(
                    "Bingo requires "
                            + size
                            + " distinct objectives, but only "
                            + selection.picked.size()
                            + " matched the task types, weights and filters");
        }
        Collections.shuffle(selection.picked, rng);
        return selection.picked.stream()
                .map(
                        task ->
                                new GameTask(
                                        settings.seedTasks().contains(task)
                                                ? task
                                                : maybeCraftify(task, rng)))
                .toList();
    }

    /** One card shares subjects, category exclusions and tag caps across all sampling passes. */
    private static final class Selection {
        private final TagFilters filters;
        private final Random rng;
        private final int[] weights;
        private final Set<String> usedSubjects = new HashSet<>();
        private final Set<String> categories = new HashSet<>();
        private final Map<String, Integer> tagCounts = new HashMap<>();
        private final List<TaskData> picked = new ArrayList<>();

        private Selection(TagFilters filters, Random rng, int[] weights) {
            this.filters = filters;
            this.rng = rng;
            this.weights = weights;
        }

        private boolean available(TaskData task, String category) {
            return (category == null || !categories.contains(category))
                    && !hasCollision(task, usedSubjects)
                    && !exceedsCap(task, filters, tagCounts);
        }

        private void add(TaskData task, String category) {
            if (category != null) categories.add(category);
            addSubjectKeys(task, usedSubjects);
            addTagCounts(task, filters, tagCounts);
            picked.add(task);
        }

        private void pickColors(List<TaskPoolEntry> entries, int size) {
            Map<String, List<TaskPoolEntry>> byColor = new HashMap<>();
            for (var entry : entries) {
                String color = colorKey(entry.task());
                if (color != null)
                    byColor.computeIfAbsent(color, ignored -> new ArrayList<>()).add(entry);
            }
            var colors = new ArrayList<>(byColor.values());
            Collections.shuffle(colors, rng);
            for (var bucket : colors) {
                if (picked.size() == size) break;
                pickMember(bucket);
            }
        }

        /** Each category gets one weighted draw independent of its number of eligible members. */
        private void sample(List<TaskPoolEntry> entries, int target) {
            if (picked.size() >= target) return;
            Map<String, List<TaskPoolEntry>> categories = new HashMap<>();
            List<List<TaskPoolEntry>> buckets = new ArrayList<>();
            for (var entry : entries) {
                if (entry.category() == null) buckets.add(List.of(entry));
                else
                    categories
                            .computeIfAbsent(entry.category(), ignored -> new ArrayList<>())
                            .add(entry);
            }
            buckets.addAll(categories.values());

            record Keyed(List<TaskPoolEntry> bucket, double key) {}
            var keyed = new ArrayList<Keyed>(buckets.size());
            for (var bucket : buckets) {
                double weight = 0;
                for (var entry : bucket) weight += weight(entry);
                keyed.add(new Keyed(bucket, Math.pow(rng.nextDouble(), bucket.size() / weight)));
            }
            keyed.sort(Comparator.comparingDouble(Keyed::key).reversed());
            for (var key : keyed) {
                if (picked.size() == target) break;
                pickMember(key.bucket());
            }
        }

        private double weight(TaskPoolEntry entry) {
            return weightFor(entry, weights)
                    * (entry.task() instanceof OneOfTask ? ONE_OF_WEIGHT_FACTOR : 1D);
        }

        private void pickMember(List<TaskPoolEntry> bucket) {
            TaskPoolEntry selected = null;
            double total = 0;
            for (var candidate : bucket) {
                if (!available(candidate.task(), candidate.category())) continue;
                double weight = weight(candidate);
                total += weight;
                if (selected == null || rng.nextDouble() * total < weight) selected = candidate;
            }
            if (selected != null) add(selected.task(), selected.category());
        }
    }

    private static boolean exceedsCap(
            TaskData task, TagFilters filters, Map<String, Integer> tagCounts) {
        if (!filters.hasCaps()) return false;
        for (String tag : filters.tagsOf(task)) {
            Integer cap = filters.cap(tag);
            if (cap != null && tagCounts.getOrDefault(tag, 0) >= cap) return true;
        }
        return false;
    }

    private static void addTagCounts(
            TaskData task, TagFilters filters, Map<String, Integer> tagCounts) {
        if (!filters.hasCaps()) return;
        for (String tag : filters.tagsOf(task)) {
            if (filters.cap(tag) != null) tagCounts.merge(tag, 1, Integer::sum);
        }
    }

    private static boolean hasCollision(TaskData task, Set<String> usedSubjects) {
        for (String subject : subjectsOf(task)) {
            if (usedSubjects.contains(subject)) return true;
        }
        return false;
    }

    private static void addSubjectKeys(TaskData task, Set<String> usedSubjects) {
        usedSubjects.addAll(subjectsOf(task));
    }

    /**
     * All subject keys a task occupies: a single item/color for most kinds, every member for a set.
     */
    private static Set<String> subjectsOf(TaskData task) {
        Set<String> out = new HashSet<>();
        if (task instanceof OneOfTask set) {
            // A one_of can span any family (woods, stones, colours, …), so dedup only at the item
            // level:
            // every member is claimed so no individual member (or overlapping set) appears
            // elsewhere on
            // the card. We deliberately skip colour-family keys here - a whole-family set (e.g.
            // "any
            // wool") must not ban every same-coloured item from the rest of the card.
            for (Material material : set.items()) {
                out.add("item:" + material);
            }
            return out;
        }
        if (task instanceof AllOfTask set) {
            // Complete-set tasks need the same item-level exclusivity: an individual furnace can't
            // sit
            // beside "collect all furnaces" on one card.
            for (Material material : set.items()) {
                out.add("item:" + material);
            }
            return out;
        }
        if (task instanceof PotionTask potion) {
            // Claim the potion's material so an effect potion and the generic "collect a potion"
            // (or a
            // second potion of the same form) can't both land on one card.
            out.add("item:" + potion.form().material.name());
            return out;
        }
        String subject = subjectKey(task);
        if (subject != null) out.add(subject);
        String color = colorKey(task);
        if (color != null) out.add(color);
        return out;
    }

    private static String subjectKey(TaskData task) {
        if (task instanceof ItemTask itemTask) {
            return "item:" + itemTask.itemType();
        }
        if (task instanceof StatisticTask statisticTask) {
            // mine/craft share the item subject so a collect task and its craft/mine variant can't
            // co-exist; kill and untyped statistics have no item, so key on their own identity.
            StatisticHandle h = statisticTask.statistic();
            if (h.itemType() != null) return "item:" + h.itemType();
            return h.entityType() != null
                    ? "kill:" + h.entityType()
                    : "stat:" + h.statisticType().name();
        }
        if (task instanceof EventTask event) return event.objectiveId();
        if (task instanceof AdvancementTask advancementTask) {
            return "adv:"
                    + (advancementTask.advancement() == null
                            ? "unknown"
                            : advancementTask.advancement().key().value());
        }
        return null;
    }

    private static final Set<String> COLOR_SUFFIXES =
            Set.of(
                    "_DYE",
                    "_WOOL",
                    "_WOOL_SLAB",
                    "_WOOL_STAIRS",
                    "_CUSHION",
                    "_CARPET",
                    "_BED",
                    "_BANNER",
                    "_STAINED_GLASS",
                    "_STAINED_GLASS_PANE",
                    "_CONCRETE",
                    "_CONCRETE_SLAB",
                    "_CONCRETE_STAIRS",
                    "_CONCRETE_POWDER",
                    "_TERRACOTTA",
                    "_GLAZED_TERRACOTTA",
                    "_CANDLE",
                    "_HARNESS");

    private static final Set<String> DYE_COLORS =
            Arrays.stream(DyeColor.values())
                    .map(Enum::name)
                    .collect(Collectors.toUnmodifiableSet());

    private static String colorKey(TaskData task) {
        Material material = null;
        if (task instanceof ItemTask itemTask) {
            material = itemTask.itemType();
        } else if (task instanceof StatisticTask statisticTask
                && statisticTask.statistic().itemType() != null) {
            material = statisticTask.statistic().itemType();
        }
        return colorKeyFor(material);
    }

    static String colorKeyFor(Material material) {
        if (material == null) return null;
        String name = material.name();
        for (String suffix : COLOR_SUFFIXES) {
            if (name.endsWith(suffix)) {
                String prefix = name.substring(0, name.length() - suffix.length());
                if (DYE_COLORS.contains(prefix)) {
                    return "color:" + prefix;
                }
            }
        }
        return null;
    }

    /** Selection weight for one entry. A zero weight excludes it before category grouping. */
    private static int weightFor(TaskPoolEntry entry, int[] dw) {
        if (dw == null) return entry.difficulty().weight;
        int ord = entry.difficulty().ordinal();
        return ord < dw.length ? dw[ord] : 0;
    }

    /**
     * With probability {@link #CRAFT_CONVERSION_CHANCE}, rerolls an item-collect task into a "craft
     * that item" task — but only when the item is actually craftable. The subject identity is
     * preserved, so this never reintroduces a collect/craft duplicate on one card.
     */
    private TaskData maybeCraftify(TaskData task, Random rng) {
        if (!(task instanceof ItemTask itemTask)) return task;
        if (rng.nextDouble() >= CRAFT_CONVERSION_CHANCE) return task;
        if (!craftable.contains(itemTask.itemType())) return task;
        return new StatisticTask(
                new StatisticHandle(Statistic.CRAFT_ITEM, itemTask.itemType()),
                itemTask.count(),
                itemTask.dimension());
    }
}

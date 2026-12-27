package ink.ziip.championshipscore.games.craftingfeast.mechanics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.inventory.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Checks order reachability using the server's vanilla recipes; never registers a recipe. */
public final class FeastVanillaRecipes {
    private static final List<Material> KITCHEN_TOOLS =
            List.of(Material.NETHERITE_PICKAXE, Material.NETHERITE_AXE, Material.NETHERITE_SHOVEL);
    private static final String BLOCK_TABLES = "data/minecraft/loot_table/blocks/";
    private static final ConcurrentHashMap<Material, Set<Material>> RESOURCE_DROPS =
            new ConcurrentHashMap<>();

    private FeastVanillaRecipes() {}

    public record Reachability(Set<Material> raw, Set<Material> available, Set<Material> made) {
        public static final Reachability EMPTY = new Reachability(Set.of(), Set.of(), Set.of());

        public Reachability {
            raw =
                    raw == null || raw.isEmpty()
                            ? Set.of()
                            : Collections.unmodifiableSet(EnumSet.copyOf(raw));
            available =
                    available == null || available.isEmpty()
                            ? Set.of()
                            : Collections.unmodifiableSet(EnumSet.copyOf(available));
            made =
                    made == null || made.isEmpty()
                            ? Set.of()
                            : Collections.unmodifiableSet(EnumSet.copyOf(made));
        }

        public boolean canFulfill(FeastRequest request) {
            return !Collections.disjoint(request.answers(), request.clue() ? available : made);
        }
    }

    public static Set<Material> rawAvailableMaterials(CraftingFeastConfig config) {
        Set<Material> raw = EnumSet.noneOf(Material.class);
        config.supplyBarrels().forEach(s -> raw.addAll(s.items().keySet()));
        for (Material material : config.resourcePoints().keySet()) {
            raw.addAll(resourceDrops(material));
        }
        return raw.isEmpty() ? Set.of() : Collections.unmodifiableSet(raw);
    }

    public static Reachability reachability(CraftingFeastConfig config) {
        Set<Material> raw = rawAvailableMaterials(config);
        Set<Material> stations = config.workstationPoints().keySet();
        if (raw.isEmpty() || stations.isEmpty() || Bukkit.getServer() == null)
            return new Reachability(raw, raw, Set.of());
        Iterator<Recipe> iterator = Bukkit.recipeIterator();
        if (iterator == null) return new Reachability(raw, raw, Set.of());
        List<Recipe> recipes = new ArrayList<>();
        iterator.forEachRemaining(
                recipe -> {
                    if (recipe instanceof Keyed keyed
                            && keyed.getKey().getNamespace().equals(NamespacedKey.MINECRAFT))
                        recipes.add(recipe);
                });
        return reachability(raw, stations, recipes);
    }

    public static Reachability reachability(
            Set<Material> raw, Set<Material> stations, Iterable<Recipe> recipes) {
        if (raw == null || raw.isEmpty()) return Reachability.EMPTY;
        Set<Material> available = EnumSet.copyOf(raw);
        if (stations == null || stations.isEmpty() || recipes == null)
            return new Reachability(raw, available, Set.of());
        Set<Material> made = EnumSet.noneOf(Material.class);
        boolean changed;
        do {
            changed = false;
            for (Recipe recipe : recipes) {
                List<RecipeChoice> ingredients = ingredients(recipe, stations);
                if (ingredients.isEmpty()
                        || !ingredients.stream().allMatch(c -> matches(c, available))) continue;
                Material result = recipe.getResult().getType();
                made.add(result);
                changed |= available.add(result);
            }
        } while (changed);
        return new Reachability(raw, available, made);
    }

    public static void validate(CraftingFeastConfig config) {
        Reachability reachability = reachability(config);
        for (var request : config.allRequests())
            if (!reachability.canFulfill(request))
                throw new IllegalArgumentException("Unreachable vanilla request: " + request.id());
    }

    public static void validateMounted(CraftingFeastConfig config) {
        config.validateHeight(config.getSpawn().getWorld());
        config.resourceLocations()
                .forEach(
                        (material, locations) -> {
                            for (Location location : locations) {
                                if (location.getBlock().getType() != material)
                                    throw new IllegalArgumentException(
                                            "Missing Crafting Feast resource: " + location);
                            }
                        });
        config.workstationLocations()
                .forEach(
                        (material, locations) -> {
                            for (Location location : locations)
                                if (location.getBlock().getType() != material)
                                    throw new IllegalArgumentException(
                                            "Missing Crafting Feast workstation: " + location);
                        });
        for (Location bin : config.trashBinLocations())
            if (bin.getBlock().getType() != Material.COMPOSTER)
                throw new IllegalArgumentException("Missing Crafting Feast trash bin: " + bin);
        for (var supply : config.supplyBarrels())
            if (config.supplyLocation(supply).getBlock().getType() != Material.BARREL)
                throw new IllegalArgumentException(
                        "Missing Crafting Feast supply barrel: " + supply.location());
        validate(config);
    }

    /** All possible drops over repeated harvests with the kitchen's unenchanted tools. */
    public static Set<Material> resourceDrops(Material block) {
        Server server = Bukkit.getServer();
        ClassLoader serverLoader =
                server != null
                        ? server.getClass().getClassLoader()
                        : FeastVanillaRecipes.class.getClassLoader();
        return resourceDrops(block, serverLoader, true);
    }

    static Set<Material> resourceDrops(
            Material block, ClassLoader dataLoader, boolean checkBlockData) {
        if (dataLoader == null || dataLoader.getResource(BLOCK_TABLES + "stone.json") == null)
            return fallbackResourceDrops(block);
        if (checkBlockData
                && Bukkit.getServer() != null
                && dataLoader == Bukkit.getServer().getClass().getClassLoader()) {
            return RESOURCE_DROPS.computeIfAbsent(block, key -> readDrops(key, dataLoader, true));
        }
        return readDrops(block, dataLoader, checkBlockData);
    }

    private static Set<Material> readDrops(
            Material block, ClassLoader dataLoader, boolean checkBlockData) {
        if (checkBlockData) {
            if (block.getHardness() < 0) return Set.of();
            BlockData data = block.createBlockData();
            if (data.requiresCorrectToolForDrops()
                    && KITCHEN_TOOLS.stream()
                            .noneMatch(tool -> data.isPreferredTool(new ItemStack(tool))))
                return Set.of();
        }
        String path = BLOCK_TABLES + block.name().toLowerCase(Locale.ROOT) + ".json";
        try (var stream = dataLoader.getResourceAsStream(path)) {
            if (stream == null) return Set.of();
            JsonObject table =
                    JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                            .getAsJsonObject();
            if (!table.has("pools")) return Set.of();
            Set<Material> drops = EnumSet.noneOf(Material.class);
            for (JsonElement element : table.getAsJsonArray("pools")) {
                JsonObject pool = element.getAsJsonObject();
                if (conditions(pool) == ConditionResult.NEVER) continue;
                for (JsonElement entry : pool.getAsJsonArray("entries"))
                    drops.addAll(evaluateEntry(entry.getAsJsonObject()).items());
            }
            return Set.copyOf(drops);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read block loot table " + path, e);
        }
    }

    private enum ConditionResult {
        ALWAYS,
        MAYBE,
        NEVER;

        ConditionResult inverted() {
            return switch (this) {
                case ALWAYS -> NEVER;
                case MAYBE -> MAYBE;
                case NEVER -> ALWAYS;
            };
        }

        ConditionResult and(ConditionResult other) {
            if (this == NEVER || other == NEVER) return NEVER;
            return this == MAYBE || other == MAYBE ? MAYBE : ALWAYS;
        }
    }

    private static ConditionResult conditions(JsonObject node) {
        return condition(node.get("condition")).and(condition(node.get("conditions")));
    }

    private static ConditionResult condition(JsonElement value) {
        if (value == null) return ConditionResult.ALWAYS;
        if (value.isJsonArray()) return terms(value.getAsJsonArray(), false);
        if (value.isJsonPrimitive()) return reference(value.getAsString());
        JsonObject test = value.getAsJsonObject();
        // Minecraft 26.3 uses "type" where earlier tables used "condition".
        String type = test.get(test.has("type") ? "type" : "condition").getAsString();
        return switch (type) {
            case "minecraft:reference" -> reference(test.get("name").getAsString());
            case "minecraft:match_tool" -> {
                String predicate = test.get("predicate").toString();
                yield predicate.contains("silk_touch")
                                || predicate.contains("shears")
                                || predicate.contains("brush")
                        ? ConditionResult.NEVER
                        : ConditionResult.ALWAYS;
            }
            case "minecraft:inverted" -> condition(test.get("term")).inverted();
            case "minecraft:any_of" -> terms(test.getAsJsonArray("terms"), true);
            case "minecraft:all_of" -> terms(test.getAsJsonArray("terms"), false);
            case "minecraft:table_bonus", "minecraft:random_chance" -> ConditionResult.MAYBE;
            default -> ConditionResult.ALWAYS;
        };
    }

    private static ConditionResult reference(String name) {
        return name.contains("can_silk_touch") || name.contains("can_shear")
                ? ConditionResult.NEVER
                : ConditionResult.ALWAYS;
    }

    private static ConditionResult terms(JsonArray terms, boolean any) {
        ConditionResult decisive = any ? ConditionResult.ALWAYS : ConditionResult.NEVER;
        ConditionResult result = decisive.inverted();
        for (JsonElement term : terms) {
            ConditionResult next = condition(term);
            if (next == decisive) return next;
            if (next == ConditionResult.MAYBE) result = next;
        }
        return result;
    }

    // A successful empty entry also prevents later alternatives from being selected.
    private record EntryResult(Set<Material> items, boolean guaranteed) {}

    private static EntryResult evaluateEntry(JsonObject entry) {
        ConditionResult condition = conditions(entry);
        if (condition == ConditionResult.NEVER) return new EntryResult(Set.of(), false);
        boolean guaranteed = condition == ConditionResult.ALWAYS;
        String type = entry.get("type").getAsString();
        switch (type) {
            case "minecraft:item" -> {
                String id = entry.get("name").getAsString();
                if (id.startsWith("minecraft:")) id = id.substring("minecraft:".length());
                Material material = Material.getMaterial(id.toUpperCase(Locale.ROOT));
                return new EntryResult(material == null ? Set.of() : Set.of(material), guaranteed);
            }
            case "minecraft:empty" -> {
                return new EntryResult(Set.of(), guaranteed);
            }
            case "minecraft:alternatives" -> {
                Set<Material> items = EnumSet.noneOf(Material.class);
                for (JsonElement child : entry.getAsJsonArray("children")) {
                    EntryResult result = evaluateEntry(child.getAsJsonObject());
                    items.addAll(result.items());
                    if (result.guaranteed()) return new EntryResult(items, guaranteed);
                }
                return new EntryResult(items, false);
            }
            case "minecraft:group", "minecraft:sequence" -> {
                Set<Material> items = EnumSet.noneOf(Material.class);
                for (JsonElement child : entry.getAsJsonArray("children")) {
                    EntryResult result = evaluateEntry(child.getAsJsonObject());
                    items.addAll(result.items());
                    if (type.equals("minecraft:sequence") && !result.guaranteed()) {
                        guaranteed = false;
                        if (result.items().isEmpty()) break;
                    }
                }
                return new EntryResult(items, guaranteed);
            }
            default -> {
                return new EntryResult(Set.of(), false);
            }
        }
    }

    private static Set<Material> fallbackResourceDrops(Material block) {
        return switch (block) {
            case CLAY -> Set.of(Material.CLAY_BALL);
            case STONE -> Set.of(Material.COBBLESTONE);
            case DEEPSLATE -> Set.of(Material.COBBLED_DEEPSLATE);
            case GRAVEL -> Set.of(Material.GRAVEL, Material.FLINT);
            case COAL_ORE, DEEPSLATE_COAL_ORE -> Set.of(Material.COAL);
            case IRON_ORE, DEEPSLATE_IRON_ORE -> Set.of(Material.RAW_IRON);
            case COPPER_ORE, DEEPSLATE_COPPER_ORE -> Set.of(Material.RAW_COPPER);
            case GOLD_ORE, DEEPSLATE_GOLD_ORE -> Set.of(Material.RAW_GOLD);
            case NETHER_GOLD_ORE -> Set.of(Material.GOLD_NUGGET);
            case NETHER_QUARTZ_ORE -> Set.of(Material.QUARTZ);
            case REDSTONE_ORE, DEEPSLATE_REDSTONE_ORE -> Set.of(Material.REDSTONE);
            case LAPIS_ORE, DEEPSLATE_LAPIS_ORE -> Set.of(Material.LAPIS_LAZULI);
            case DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE -> Set.of(Material.DIAMOND);
            case EMERALD_ORE, DEEPSLATE_EMERALD_ORE -> Set.of(Material.EMERALD);
            case GILDED_BLACKSTONE -> Set.of(Material.GILDED_BLACKSTONE, Material.GOLD_NUGGET);
            case AMETHYST_CLUSTER -> Set.of(Material.AMETHYST_SHARD);
            case GLOWSTONE -> Set.of(Material.GLOWSTONE_DUST);
            case SEA_LANTERN -> Set.of(Material.PRISMARINE_CRYSTALS);
            case MELON -> Set.of(Material.MELON_SLICE);
            case SNOW, SNOW_BLOCK -> Set.of(Material.SNOWBALL);
            case BOOKSHELF -> Set.of(Material.BOOK);
            case CREAKING_HEART -> Set.of(Material.RESIN_CLUMP);
            case CHORUS_PLANT -> Set.of(Material.CHORUS_FRUIT);
            case CRIMSON_NYLIUM, WARPED_NYLIUM -> Set.of(Material.NETHERRACK);
            case GRASS_BLOCK, DIRT_PATH, FARMLAND, PODZOL, MYCELIUM -> Set.of(Material.DIRT);
            case CAMPFIRE -> Set.of(Material.CHARCOAL);
            case SOUL_CAMPFIRE -> Set.of(Material.SOUL_SOIL);
            case ENDER_CHEST -> Set.of(Material.OBSIDIAN);
            case GLASS, ICE, PACKED_ICE, BLUE_ICE, BEDROCK, BARRIER, REINFORCED_DEEPSLATE, COBWEB ->
                    Set.of();
            default -> Set.of(block);
        };
    }

    private static boolean matches(RecipeChoice choice, Set<Material> available) {
        if (choice instanceof RecipeChoice.MaterialChoice materials)
            return materials.getChoices().stream().anyMatch(available::contains);
        return false;
    }

    private static List<RecipeChoice> ingredients(Recipe recipe, Set<Material> stations) {
        if (stations.contains(Material.CRAFTING_TABLE)) {
            if (recipe instanceof ShapedRecipe shaped)
                return shaped.getChoiceMap().values().stream().filter(Objects::nonNull).toList();
            if (recipe instanceof ShapelessRecipe shapeless) return shapeless.getChoiceList();
        }
        if (recipe instanceof FurnaceRecipe furnace && stations.contains(Material.FURNACE))
            return List.of(furnace.getInputChoice());
        if (recipe instanceof SmokingRecipe smoking && stations.contains(Material.SMOKER))
            return List.of(smoking.getInputChoice());
        if (recipe instanceof BlastingRecipe blasting && stations.contains(Material.BLAST_FURNACE))
            return List.of(blasting.getInputChoice());
        if (recipe instanceof StonecuttingRecipe cutting && stations.contains(Material.STONECUTTER))
            return List.of(cutting.getInputChoice());
        return List.of();
    }
}

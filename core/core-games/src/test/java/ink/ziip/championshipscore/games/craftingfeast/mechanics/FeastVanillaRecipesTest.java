package ink.ziip.championshipscore.games.craftingfeast.mechanics;

import static ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes.resourceDrops;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.BlockType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

class FeastVanillaRecipesTest {
    @Test
    void missingDatapackUsesRegistryFreeFallback() {
        ClassLoader empty = new ClassLoader(null) {};
        assertEquals(Set.of(Material.CLAY_BALL), resourceDrops(Material.CLAY, empty, false));
        assertEquals(
                Set.of(Material.QUARTZ), resourceDrops(Material.NETHER_QUARTZ_ORE, empty, false));
        assertEquals(
                Set.of(Material.COBBLED_DEEPSLATE),
                resourceDrops(Material.DEEPSLATE, empty, false));
        assertEquals(Set.of(Material.COBBLESTONE), resourceDrops(Material.STONE, empty, false));
        assertEquals(
                Set.of(Material.GRAVEL, Material.FLINT),
                resourceDrops(Material.GRAVEL, empty, false));
        assertEquals(Set.of(), resourceDrops(Material.GLASS, empty, false));
        assertEquals(Set.of(Material.OAK_LOG), resourceDrops(Material.OAK_LOG, empty, false));
    }

    @Test
    void vanillaTablesExcludeSilkTouchAndKeepAllPossibleDrops() {
        String gravel =
                """
                {"pools":[{"rolls":1,"entries":[
                  {"type":"minecraft:alternatives","children":[
                    {"type":"minecraft:item","name":"minecraft:gravel",
                     "condition":"minecraft:tool/can_silk_touch"},
                    {"type":"minecraft:alternatives",
                     "condition":{"type":"minecraft:survives_explosion"},
                     "children":[
                       {"type":"minecraft:item","name":"minecraft:flint",
                        "condition":{"type":"minecraft:table_bonus","enchantment":"minecraft:fortune",
                                     "chances":[0.1,0.14285715,0.25,1.0]}},
                       {"type":"minecraft:item","name":"minecraft:gravel"}
                     ]}
                  ]}
                ]}]}
                """;
        String glass =
                """
                {"pools":[{"rolls":1,"condition":"minecraft:tool/can_silk_touch",
                  "entries":[{"type":"minecraft:item","name":"minecraft:glass"}]}]}
                """;
        String leaves =
                """
                {"pools":[
                  {"rolls":1,"entries":[{"type":"minecraft:alternatives","children":[
                    {"type":"minecraft:item","name":"minecraft:oak_leaves",
                     "condition":{"type":"minecraft:any_of",
                       "terms":["minecraft:tool/can_shear","minecraft:tool/can_silk_touch"]}},
                    {"type":"minecraft:item","name":"minecraft:oak_sapling",
                     "condition":{"type":"minecraft:all_of","terms":[
                       {"type":"minecraft:survives_explosion"},
                       {"type":"minecraft:table_bonus","enchantment":"minecraft:fortune",
                        "chances":[0.05,0.0625,0.083333336,0.1]}]}}
                  ]}]},
                  {"rolls":1,"condition":{"type":"minecraft:inverted","term":{
                     "type":"minecraft:any_of",
                     "terms":["minecraft:tool/can_shear","minecraft:tool/can_silk_touch"]}},
                   "entries":[{"type":"minecraft:item","name":"minecraft:stick",
                     "condition":{"type":"minecraft:table_bonus","enchantment":"minecraft:fortune",
                                  "chances":[0.02,0.022222223,0.025,0.033333335,0.1]}}]},
                  {"rolls":1,"condition":{"type":"minecraft:inverted","term":{
                     "type":"minecraft:any_of",
                     "terms":["minecraft:tool/can_shear","minecraft:tool/can_silk_touch"]}},
                   "entries":[{"type":"minecraft:item","name":"minecraft:apple",
                     "condition":{"type":"minecraft:table_bonus","enchantment":"minecraft:fortune",
                                  "chances":[0.005,0.0055555557,0.00625,0.008333334,0.025]}}]}
                ]}
                """;
        ClassLoader data =
                datapack(
                        Map.of(
                                "stone.json", silkAlternative("stone", "cobblestone"),
                                "clay.json", silkAlternative("clay", "clay_ball"),
                                "nether_quartz_ore.json",
                                        silkAlternative("nether_quartz_ore", "quartz"),
                                "deepslate.json", silkAlternative("deepslate", "cobbled_deepslate"),
                                "gravel.json", gravel,
                                "glass.json", glass,
                                "oak_leaves.json", leaves));

        assertEquals(Set.of(Material.COBBLESTONE), resourceDrops(Material.STONE, data, false));
        assertEquals(Set.of(Material.CLAY_BALL), resourceDrops(Material.CLAY, data, false));
        assertEquals(
                Set.of(Material.QUARTZ), resourceDrops(Material.NETHER_QUARTZ_ORE, data, false));
        assertEquals(
                Set.of(Material.COBBLED_DEEPSLATE), resourceDrops(Material.DEEPSLATE, data, false));
        assertEquals(
                Set.of(Material.GRAVEL, Material.FLINT),
                resourceDrops(Material.GRAVEL, data, false));
        assertEquals(Set.of(), resourceDrops(Material.GLASS, data, false));
        assertEquals(
                Set.of(Material.OAK_SAPLING, Material.STICK, Material.APPLE),
                resourceDrops(Material.OAK_LEAVES, data, false));
        assertEquals(Set.of(), resourceDrops(Material.BEDROCK, data, false));
        // This block would drop itself in the fallback. The datapack is authoritative.
        assertEquals(Set.of(), resourceDrops(Material.OAK_LOG, data, false));
    }

    @Test
    void onlyGuaranteedEntriesStopAlternativesIncludingEmptyEntries() {
        String table =
                """
                {"pools":[{"entries":[
                  {"type":"minecraft:alternatives","children":[
                    {"type":"minecraft:alternatives",
                     "condition":{"type":"minecraft:random_chance","chance":0.3},
                     "children":[{"type":"minecraft:item","name":"minecraft:gold_nugget"}]},
                    {"type":"minecraft:item","name":"minecraft:diamond",
                     "conditions":[{"condition":"minecraft:reference",
                                    "name":"minecraft:tool/can_shear"}]},
                    {"type":"minecraft:item","name":"minecraft:flint",
                     "condition":{"type":"minecraft:inverted",
                       "term":{"type":"minecraft:any_of","terms":[
                         "minecraft:tool/can_silk_touch",{"type":"minecraft:table_bonus"}]}}},
                    {"type":"minecraft:item","name":"minecraft:stick",
                     "conditions":[{"type":"minecraft:random_chance","chance":0.5}]},
                    {"type":"minecraft:empty"},
                    {"type":"minecraft:item","name":"minecraft:coal"}
                  ]}
                ]}]}
                """;
        assertEquals(
                Set.of(Material.GOLD_NUGGET, Material.FLINT, Material.STICK),
                resourceDrops(Material.STONE, datapack(Map.of("stone.json", table)), false));
    }

    @Test
    void combinedConditionsRequireBothSingularAndPluralChecks() {
        String table =
                """
                {"pools":[
                  {"condition":{"type":"minecraft:survives_explosion"},
                   "conditions":["minecraft:tool/can_silk_touch"],
                   "entries":[{"type":"minecraft:item","name":"minecraft:stone"}]},
                  {"entries":[
                    {"type":"minecraft:item","name":"minecraft:gold_ingot",
                     "condition":{"type":"minecraft:any_of","terms":[]}},
                    {"type":"minecraft:item","name":"minecraft:iron_ingot",
                     "condition":"minecraft:tool/can_shear","conditions":[]},
                    {"type":"minecraft:item","name":"minecraft:coal",
                     "condition":{"type":"minecraft:all_of","terms":[
                       {"type":"minecraft:random_chance","chance":0.5},
                       {"type":"minecraft:reference","name":"minecraft:tool/can_silk_touch"}]}},
                    {"type":"minecraft:item","name":"minecraft:book",
                     "condition":{"type":"minecraft:inverted","term":{"type":"minecraft:any_of",
                       "terms":["minecraft:tool/can_shear",{"type":"minecraft:match_block"}]}}},
                    {"type":"minecraft:item","name":"minecraft:apple",
                     "condition":{"type":"minecraft:all_of","terms":[]}}
                  ]}
                ]}
                """;
        assertEquals(
                Set.of(Material.APPLE),
                resourceDrops(Material.STONE, datapack(Map.of("stone.json", table)), false));
    }

    @Test
    void groupsKeepSiblingsAndSequencesStopAtExcludedTools() {
        String table =
                """
                {"pools":[{"entries":[{"type":"minecraft:group","children":[
                  {"type":"minecraft:sequence","children":[
                    {"type":"minecraft:item","name":"minecraft:stick"},
                    {"type":"minecraft:item","name":"minecraft:coal",
                     "condition":{"type":"minecraft:match_tool",
                                  "predicate":{"items":"minecraft:brush"}}},
                    {"type":"minecraft:item","name":"minecraft:apple"}
                  ]},
                  {"type":"minecraft:item","name":"minecraft:book",
                   "condition":{"type":"minecraft:match_tool",
                                "predicate":{"items":"minecraft:shears"}}},
                  {"type":"minecraft:item","name":"minecraft:glass",
                   "condition":{"type":"minecraft:match_tool",
                                "predicate":{"enchantments":"minecraft:silk_touch"}}},
                  {"type":"minecraft:alternatives","children":[
                    {"type":"minecraft:item","name":"minecraft:amethyst_shard",
                     "condition":{"type":"minecraft:match_tool",
                                  "predicate":{"items":"#minecraft:cluster_max_harvestables"}}},
                    {"type":"minecraft:item","name":"minecraft:iron_ingot"}
                  ]}
                ]}]}]}
                """;
        assertEquals(
                Set.of(Material.STICK, Material.AMETHYST_SHARD),
                resourceDrops(Material.STONE, datapack(Map.of("stone.json", table)), false));
    }

    private static String silkAlternative(String block, String drop) {
        return """
        {"type":"minecraft:block","pools":[{"rolls":1,"entries":[
          {"type":"minecraft:alternatives","children":[
            {"type":"minecraft:item","condition":"minecraft:tool/can_silk_touch","name":"minecraft:%s"},
            {"type":"minecraft:item","name":"minecraft:%s"}
          ]}
        ]}]}
        """
                .formatted(block, drop);
    }

    private static ClassLoader datapack(Map<String, String> tables) {
        return new ClassLoader(null) {
            private static final String PREFIX = "data/minecraft/loot_table/blocks/";

            @Override
            public URL getResource(String name) {
                // Only the existence probe needs a non-null URL.
                return name.equals(PREFIX + "stone.json") && tables.containsKey("stone.json")
                        ? FeastVanillaRecipesTest.class.getResource("FeastVanillaRecipesTest.class")
                        : null;
            }

            @Override
            public InputStream getResourceAsStream(String name) {
                if (!name.startsWith(PREFIX)) return null;
                String json = tables.get(name.substring(PREFIX.length()));
                return json == null
                        ? null
                        : new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
            }
        };
    }

    @Test
    void smeltingClayBallsUnlocksBricksOnTheNextRecipePass() throws Exception {
        validate(
                Material.CLAY,
                Material.BRICKS,
                recipe(ShapedRecipe.class, Material.BRICK, Material.BRICKS),
                recipe(FurnaceRecipe.class, Material.CLAY_BALL, Material.BRICK));
    }

    @Test
    void quartzFromOreUnlocksDaylightDetector() throws Exception {
        validate(
                Material.NETHER_QUARTZ_ORE,
                Material.DAYLIGHT_DETECTOR,
                recipe(ShapedRecipe.class, Material.QUARTZ, Material.DAYLIGHT_DETECTOR));
    }

    @Test
    void cobbledDeepslateUnlocksPolishedDeepslate() throws Exception {
        validate(
                Material.DEEPSLATE,
                Material.POLISHED_DEEPSLATE,
                recipe(
                        ShapedRecipe.class,
                        Material.COBBLED_DEEPSLATE,
                        Material.POLISHED_DEEPSLATE));
    }

    @Test
    void glassCannotSupplyGlassPanesWithoutSilkTouch() {
        var error =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                validate(
                                        Material.GLASS,
                                        Material.GLASS_PANE,
                                        recipe(
                                                ShapedRecipe.class,
                                                Material.GLASS,
                                                Material.GLASS_PANE)));
        assertEquals("Unreachable vanilla request: glass_pane", error.getMessage());
    }

    private static void validate(Material resource, Material request, Recipe... recipes)
            throws Exception {
        var config = allocate(CraftingFeastConfig.class);
        var yaml = new YamlConfiguration();
        yaml.set(
                "resources." + resource.name(), List.of(java.util.Map.of("x", 0, "y", 64, "z", 0)));
        yaml.set("workstations.CRAFTING_TABLE", List.of(java.util.Map.of("x", 1, "y", 64, "z", 0)));
        if (Arrays.stream(recipes).anyMatch(FurnaceRecipe.class::isInstance))
            yaml.set("workstations.FURNACE", List.of(java.util.Map.of("x", 2, "y", 64, "z", 0)));
        String id = request.name().toLowerCase(Locale.ROOT);
        yaml.set("requests." + id + ".material", request.name());
        yaml.set("requests." + id + ".points", 10);
        config.setResources(yaml.getConfigurationSection("resources"));
        config.setWorkstations(yaml.getConfigurationSection("workstations"));
        config.setRequests(yaml.getConfigurationSection("requests"));

        var server = field(Bukkit.class, "server");
        var previousServer = Bukkit.getServer();
        var blockType = field(Material.class, "blockType");
        Map<Material, Object> previousTypes = new EnumMap<>(Material.class);
        try {
            server.set(
                    null,
                    proxy(
                            Server.class,
                            (p, method, args) -> {
                                if (method.getName().equals("recipeIterator"))
                                    return List.of(recipes).iterator();
                                throw new AssertionError(
                                        "Unexpected server access: " + method.getName());
                            }));
            // Config parsing checks isBlock and isAir through Paper's registry.
            Supplier<BlockType> block = () -> proxy(BlockType.class, (p, method, args) -> false);
            for (Material material : List.of(resource, Material.CRAFTING_TABLE, Material.FURNACE)) {
                previousTypes.put(material, blockType.get(material));
                blockType.set(material, block);
            }
            FeastVanillaRecipes.validate(config);
        } finally {
            server.set(null, previousServer);
            for (var entry : previousTypes.entrySet())
                blockType.set(entry.getKey(), entry.getValue());
        }
    }

    // Paper validates recipe inputs against the server registry in its constructors.
    private static Recipe recipe(Class<? extends Recipe> type, Material input, Material output)
            throws ReflectiveOperationException {
        var choice = allocate(RecipeChoice.MaterialChoice.class);
        set(choice, "choices", List.of(input));
        var recipe = allocate(type);
        set(recipe, "key", NamespacedKey.minecraft(output.name().toLowerCase(Locale.ROOT)));
        set(recipe, "output", stack(output));
        if (recipe instanceof ShapedRecipe) set(recipe, "ingredients", Map.of('X', choice));
        else set(recipe, "ingredient", choice);
        return recipe;
    }

    private static ItemStack stack(Material type) {
        return new ItemStack() {
            @Override
            public Material getType() {
                return type;
            }

            @Override
            public ItemStack clone() {
                return this;
            }
        };
    }
}

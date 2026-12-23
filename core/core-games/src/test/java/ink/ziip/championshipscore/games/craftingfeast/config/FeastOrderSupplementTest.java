package ink.ziip.championshipscore.games.craftingfeast.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.craftingfeast.mechanics.FeastVanillaRecipes;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastGuestProfile;
import ink.ziip.championshipscore.games.craftingfeast.model.FeastRequest;

import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

class FeastOrderSupplementTest {
    private static final Set<String> VALID_PROFESSIONS =
            Set.of(
                    "armorer",
                    "butcher",
                    "cartographer",
                    "cleric",
                    "farmer",
                    "fisherman",
                    "fletcher",
                    "leatherworker",
                    "librarian",
                    "mason",
                    "shepherd",
                    "toolsmith",
                    "weaponsmith");

    private static final Set<String> VALID_BIOMES =
            Set.of("plains", "desert", "savanna", "snow", "taiga", "jungle", "swamp");

    @Test
    void bundledCatalogParsesCleanlyWithUniqueIdsAndValidMetadata() {
        FeastOrderSupplement.Catalog catalog = FeastOrderSupplement.catalog();
        assertFalse(catalog.menuRequests().isEmpty());
        long exactCount = catalog.menuRequests().stream().filter(r -> !r.clue()).count();
        long clueCount = catalog.menuRequests().stream().filter(FeastRequest::clue).count();
        assertTrue(exactCount >= 140, "Expected >= 140 supplementary exact orders");
        assertTrue(clueCount >= 55, "Expected >= 55 supplementary clue orders");
        assertEquals(8, catalog.specialByEntity().size());

        Set<String> allIds = new HashSet<>();
        Set<Material> exactMaterials = EnumSet.noneOf(Material.class);
        for (FeastRequest req : catalog.menuRequests()) {
            assertTrue(allIds.add(req.id()), "Duplicate catalog ID: " + req.id());
            assertValidVillagerTags(req, true);
            if (!req.clue()) {
                assertNotEquals(
                        Material.SUSPICIOUS_STEW,
                        req.material(),
                        "Non-default component items belong only in clues");
                assertTrue(
                        exactMaterials.add(req.material()),
                        "Duplicate exact material in catalog: " + req.material());
                assertTrue(req.points() >= 100 && req.points() <= 320);
                assertEquals(0, req.points() % 5);
            }
        }

        for (var entry : catalog.specialByEntity().entrySet()) {
            assertTrue(FeastGuestProfile.ENTITIES.contains(entry.getKey()));
            assertNotEquals("VILLAGER", entry.getKey());
            assertFalse(entry.getValue().isEmpty());
            for (FeastRequest req : entry.getValue()) {
                assertTrue(allIds.add(req.id()), "Duplicate special ID: " + req.id());
                assertFalse(req.clue());
            }
        }

        long standaloneVips =
                catalog.vipEntries().values().stream()
                        .filter(FeastOrderSupplement.VipEntry::isStandaloneProfile)
                        .count();
        assertEquals(4, standaloneVips);
        for (var vip : catalog.vipEntries().values()) {
            assertFalse(vip.requests().isEmpty());
            for (FeastRequest req : vip.requests()) {
                assertTrue(allIds.add(req.id()), "Duplicate VIP ID: " + req.id());
                assertValidVillagerTags(req, true);
            }
        }
    }

    @Test
    void filtersByReachabilityPreservesMapOverridesAndHonorsToggle() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.loadFromString(
                """
                requests:
                  bread:
                    name: 面包
                    material: BREAD
                    amount: 1
                    points: 100
                    profession: farmer
                    biome: plains
                  custom_copper_pick:
                    name: 特制铜镐
                    material: COPPER_PICKAXE
                    amount: 1
                    points: 275
                    profession: toolsmith
                    biome: desert
                special-guests:
                  fox:
                    name: 狐狸
                    entity: FOX
                    bonus-percent: 50
                    requests:
                      fox_cooked_rabbit:
                        name: 熟兔肉
                        material: COOKED_RABBIT
                        amount: 1
                        points: 110
                vip-guests:
                  banquet_chef:
                    name: 御宴主厨
                    requests:
                      banquet_chef_cake:
                        name: 蛋糕
                        material: CAKE
                        amount: 1
                        points: 210
                        profession: butcher
                        biome: savanna
                """);

        var config = allocate(CraftingFeastConfig.class);
        set(config, "requests", yaml.getConfigurationSection("requests"));
        set(config, "specialGuests", yaml.getConfigurationSection("special-guests"));
        set(config, "vipGuests", yaml.getConfigurationSection("vip-guests"));
        set(config, "vipBonusPercent", 50);

        Set<Material> raw = Set.of(Material.WHEAT, Material.RAW_COPPER, Material.LEATHER);
        Set<Material> made =
                Set.of(
                        Material.BREAD,
                        Material.COPPER_PICKAXE,
                        Material.COPPER_SWORD,
                        Material.SADDLE,
                        Material.LEATHER_HORSE_ARMOR,
                        Material.RED_HARNESS,
                        Material.COOKED_RABBIT,
                        Material.COOKED_CHICKEN,
                        Material.CAKE,
                        Material.MUSHROOM_STEW);
        Set<Material> available = EnumSet.copyOf(raw);
        available.addAll(made);
        var reachability = new FeastVanillaRecipes.Reachability(raw, available, made);

        List<FeastRequest> supplementedMenu = config.menu(reachability);
        // Preserves custom_copper_pick at 275 pts without adding duplicate copper_pickaxe
        List<FeastRequest> copperPicks =
                supplementedMenu.stream()
                        .filter(r -> !r.clue() && r.material() == Material.COPPER_PICKAXE)
                        .toList();
        assertEquals(1, copperPicks.size());
        assertEquals("custom_copper_pick", copperPicks.getFirst().id());
        assertEquals(275, copperPicks.getFirst().points());

        // Adds reachable copper_sword and saddle, and matching clues (e.g. saddle clue_202 and
        // pickaxe clue_206 with NETHERITE_PICKAXE sanitized out), while excluding unreachable
        // lodestone / diamond_spear.
        assertTrue(
                supplementedMenu.stream()
                        .anyMatch(r -> !r.clue() && r.material() == Material.COPPER_SWORD));
        assertTrue(
                supplementedMenu.stream()
                        .anyMatch(r -> !r.clue() && r.material() == Material.SADDLE));
        assertTrue(supplementedMenu.stream().anyMatch(r -> r.id().equals("clue_202")));
        FeastRequest pickaxeClue =
                supplementedMenu.stream()
                        .filter(r -> r.id().equals("clue_206"))
                        .findFirst()
                        .orElseThrow();
        assertFalse(pickaxeClue.answers().contains(Material.NETHERITE_PICKAXE));
        assertTrue(pickaxeClue.answers().contains(Material.COPPER_PICKAXE));
        assertFalse(
                supplementedMenu.stream()
                        .anyMatch(r -> !r.clue() && r.material() == Material.LODESTONE));

        // Special guest FOX gains reachable fox_cooked_chicken but not unreachable orange_cushion
        List<FeastGuestProfile> specials = config.specialGuestList(reachability);
        assertEquals(1, specials.size());
        assertTrue(
                specials.getFirst().requests().stream()
                        .anyMatch(r -> r.id().equals("fox_cooked_chicken")));
        assertFalse(
                specials.getFirst().requests().stream()
                        .anyMatch(r -> r.id().equals("fox_orange_cushion")));

        // VIP banquet_chef gains mushroom_stew, and standalone royal_outfitter joins with 3
        // reachable dishes (saddle, horse armor, red harness; diamond_spear filtered out).
        List<FeastGuestProfile> vips = config.vipGuestList(reachability);
        assertEquals(2, vips.size());
        var chef =
                vips.stream().filter(g -> g.id().equals("banquet_chef")).findFirst().orElseThrow();
        assertTrue(
                chef.requests().stream()
                        .anyMatch(r -> r.id().equals("banquet_chef_mushroom_stew")));
        var outfitter =
                vips.stream()
                        .filter(g -> g.id().equals("royal_outfitter"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(3, outfitter.requests().size());
        assertTrue(outfitter.requests().stream().allMatch(reachability::canFulfill));

        // Turning off supplement-orders returns only the map-authored entries.
        config.setSupplementOrders(false);
        assertEquals(2, config.menu(reachability).size());
        assertEquals(1, config.specialGuestList(reachability).getFirst().requests().size());
        assertEquals(1, config.vipGuestList(reachability).size());
    }

    @Test
    void discardedStandaloneVipDoesNotLeakReservedIds() {
        List<FeastGuestProfile> rawVips =
                List.of(
                        new FeastGuestProfile(
                                "banquet_chef",
                                "御宴主厨",
                                "VILLAGER",
                                65,
                                List.of(
                                        new FeastRequest(
                                                "banquet_chef_cake",
                                                "蛋糕",
                                                Material.CAKE,
                                                1,
                                                210,
                                                "butcher",
                                                "savanna"))));
        Set<Material> made =
                Set.of(
                        Material.CAKE,
                        Material.MUSHROOM_STEW,
                        // Only 1 of copper_artisan's 4 dishes is reachable -> discarded (< 2)
                        Material.COPPER_CHEST,
                        // 2 of pale_botanist's 4 dishes are reachable -> admitted
                        Material.CREAKING_HEART,
                        Material.GOLDEN_DANDELION);
        var reachability = new FeastVanillaRecipes.Reachability(Set.of(), made, made);
        Set<String> reserved = new HashSet<>();
        List<FeastGuestProfile> vips =
                FeastOrderSupplement.supplementVipGuests(rawVips, 50, reserved, reachability);
        assertEquals(2, vips.size());
        // Existing VIP preserves its custom 65% bonusPercent
        assertEquals(65, vips.getFirst().bonusPercent());
        assertEquals("pale_botanist", vips.get(1).id());
        assertEquals(50, vips.get(1).bonusPercent());
    }

    /** Clues are read at a glance over a guest's head; map and pool share this wording rule. */
    @Test
    void cluesAreShortAndUnique() {
        Set<String> names = new HashSet<>();
        for (FeastRequest clue : FeastOrderSupplement.catalog().menuRequests()) {
            if (!clue.clue()) continue;
            assertTrue(names.add(clue.name()), "Duplicate clue: " + clue.name());
            assertTrue(clue.name().length() <= 12, "Clue is too long: " + clue.name());
        }
    }

    /** VIPs and special guests order plain items: no ornamental words around the item name. */
    @Test
    void guestDishesUseThePlainItemName() {
        var catalog = FeastOrderSupplement.catalog();
        Map<Material, String> names = new EnumMap<>(Material.class);
        for (FeastRequest order : catalog.menuRequests())
            if (!order.clue()) names.put(order.material(), order.name());
        List<FeastRequest> dishes = new ArrayList<>();
        catalog.specialByEntity().values().forEach(dishes::addAll);
        catalog.vipEntries().values().forEach(vip -> dishes.addAll(vip.requests()));
        for (FeastRequest dish : dishes) {
            // The first name seen counts for items the ordinary pool does not sell.
            String plain = names.putIfAbsent(dish.material(), dish.name());
            if (plain != null) assertEquals(plain, dish.name(), dish.id());
        }
    }

    /**
     * A clue that accepts one color, wood or oxidation stage of a family must accept all of them.
     * Woods come from the planks in {@link Material}, so a new wood type fails here until added.
     */
    @Test
    void clueAnswersCoverEveryVariantOfAnAcceptedFamily() {
        List<String> colors = Arrays.stream(DyeColor.values()).map(c -> c.name() + "_").toList();
        List<String> woods =
                Arrays.stream(Material.values())
                        .filter(m -> !m.isLegacy() && m.name().endsWith("_PLANKS"))
                        .map(m -> m.name().replace("PLANKS", ""))
                        .toList();
        assertTrue(woods.contains("POPLAR_"));
        List<String> stages =
                List.of(
                        "",
                        "EXPOSED_",
                        "WEATHERED_",
                        "OXIDIZED_",
                        "WAXED_",
                        "WAXED_EXPOSED_",
                        "WAXED_WEATHERED_",
                        "WAXED_OXIDIZED_");
        for (FeastRequest clue : FeastOrderSupplement.catalog().menuRequests()) {
            if (!clue.clue()) continue;
            for (Material answer : clue.answers()) {
                String name = answer.name();
                if (name.startsWith("WHITE_")) assertVariants(clue, colors, name.substring(6));
                if (name.startsWith("OAK_")) assertVariants(clue, woods, name.substring(4));
                if (name.startsWith("COPPER_")) assertVariants(clue, stages, name);
            }
        }
    }

    private static void assertVariants(FeastRequest clue, List<String> prefixes, String suffix) {
        for (String prefix : prefixes) {
            Material variant = Material.getMaterial(prefix + suffix);
            if (variant != null)
                assertTrue(
                        clue.answers().contains(variant),
                        clue.id() + " is missing answer " + variant);
        }
    }

    private static void assertValidVillagerTags(FeastRequest req, boolean required) {
        if (required) {
            assertNotNull(req.profession(), "Missing profession: " + req.id());
            assertNotNull(req.biome(), "Missing biome: " + req.id());
        }
        if (req.profession() != null)
            assertTrue(
                    VALID_PROFESSIONS.contains(req.profession()),
                    "Invalid profession on " + req.id() + ": " + req.profession());
        if (req.biome() != null)
            assertTrue(
                    VALID_BIOMES.contains(req.biome()),
                    "Invalid biome on " + req.id() + ": " + req.biome());
    }
}

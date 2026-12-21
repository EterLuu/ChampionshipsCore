package ink.ziip.championshipscore.protocol.bingo;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.Map;

class BingoContentCatalogTest {
    private final BingoContentCatalog catalog = BingoContentCatalog.worker();

    @Test
    void retainsExistingTasksAcrossRegistryKinds() {
        assertTrue(supports("item", Map.of("material", "minecraft:red_bed")));
        assertTrue(supports("statistic", Map.of("statistic", "SLEEP_IN_BED")));
        assertTrue(supports("advancement", Map.of("key", "story/mine_stone")));
        assertTrue(supports("potion", Map.of("effect", "strength")));
        assertTrue(supports("event", Map.of("trigger", "tame", "param", "WOLF")));
        assertTrue(supports("event", Map.of("trigger", "wear", "param", "IRON")));
        assertTrue(supports("event", Map.of("trigger", "drink", "param", "WATER_BOTTLE")));
        assertTrue(supports("event", Map.of("trigger", "die", "param", "FIREWORK")));
        assertTrue(
                supports(
                        "event",
                        Map.of(
                                "trigger",
                                "kill_family",
                                "param",
                                "UNDEAD",
                                "subjects",
                                "ENTITY_TYPE=UNDEAD")));
    }

    @Test
    void acceptsTheDeployedWorkerRegistriesAndRejectsUnknownObjectives() {
        assertTrue(supports("item", Map.of("material", "STRAW_BED")));
        assertTrue(supports("item", Map.of("material", "POPLAR_PLANKS")));
        assertTrue(supports("statistic", Map.of("statistic", "SLEEP_IN_STRAW_BED")));
        assertTrue(
                supports(
                        "event",
                        Map.of("trigger", "visit_biomes", "subjects", "BIOME=DAPPLED_FOREST")));
        assertFalse(supports("advancement", Map.of("key", "minecraft:adventure/future_objective")));
    }

    @Test
    void checksEveryMemberAndPresentationReference() {
        for (String type : new String[] {"item_set", "all_of"}) {
            assertTrue(supports(type, Map.of("materials", "RED_BED,BLUE_BED")));
            assertFalse(supports(type, Map.of("materials", "RED_BED,UNKNOWN_MATERIAL")));
        }
        assertFalse(
                supports(
                        "item",
                        Map.of("material", "DIRT", "display.material", "UNKNOWN_MATERIAL")));
        assertFalse(supports("event", Map.of("trigger", "eat", "param", "UNKNOWN_MATERIAL")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        catalog.requireSupported(
                                new BingoTaskSpec(
                                        0,
                                        "unknown-statistic",
                                        "statistic",
                                        Map.of("statistic", "UNKNOWN_STATISTIC"))));
    }

    @Test
    void rejectsUnroutableEventTasksEvenWithoutAParameter() {
        assertFalse(supports("event", Map.of("trigger", "unknown")));
        assertFalse(supports("event", Map.of("trigger", "eat", "param", "COOKIE", "count", "2")));
        assertFalse(supports("event", Map.of("trigger", "craft_unique", "count", "invalid")));
        assertTrue(supports("event", Map.of("trigger", "craft_unique", "count", "2")));
        assertTrue(supports("event", Map.of("trigger", "toot_goat_horn")));
    }

    @Test
    void rejectsParametersAndSetsThatNoObserverCanSatisfy() {
        assertFalse(supports("event", Map.of("trigger", "eat")));
        assertFalse(supports("event", Map.of("trigger", "use", "param", "FURNACE")));
        assertFalse(supports("event", Map.of("trigger", "wear_duration", "param", "IRON_HELMET")));
        assertFalse(supports("event", Map.of("trigger", "toot_goat_horn", "param", "ANY")));
        assertFalse(
                supports(
                        "event",
                        Map.of(
                                "trigger",
                                "visit_biomes",
                                "count",
                                "2",
                                "subjects",
                                "BIOME=forest,BIOME=forest")));
        assertFalse(
                supports(
                        "event",
                        Map.of(
                                "trigger",
                                "unique_collect",
                                "count",
                                "2",
                                "members",
                                "APPLE,APPLE")));
        assertFalse(
                supports("event", Map.of("trigger", "eat_all", "count", "2", "members", "APPLE")));
        assertFalse(supports("event", Map.of("trigger", "craft_unique", "count", "65")));
        assertFalse(supports("event", Map.of("trigger", "reach_level", "param", "not-a-level")));
        assertTrue(
                supports("event", Map.of("trigger", "wear_duration", "param", "CARVED_PUMPKIN")));
        assertTrue(supports("event", Map.of("trigger", "reach_level", "param", "10")));
    }

    private boolean supports(String type, Map<String, String> attributes) {
        return catalog.supports(new BingoTaskSpec(0, "test", type, attributes));
    }
}

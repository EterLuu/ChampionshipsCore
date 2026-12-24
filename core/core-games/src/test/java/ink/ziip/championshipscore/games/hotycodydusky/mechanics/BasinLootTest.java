package ink.ziip.championshipscore.games.hotycodydusky.mechanics;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

class BasinLootTest {
    @Test
    void tournamentPoolExcludesPearlsAndExtendedPoolAddsClockAndTotem() {
        assertEquals(13, BasinLoot.pool(false).size());
        assertEquals(
                Set.of(
                        "MUSHROOM",
                        "CHORUS",
                        "HORN",
                        "TRIDENT",
                        "VEST",
                        "KEY",
                        "COMPASS",
                        "SMOKE",
                        "BAIT",
                        "WIND",
                        "DECOY",
                        "SLIME",
                        "COBWEB"),
                BasinLoot.pool(false).stream().map(Enum::name).collect(Collectors.toSet()));
        assertFalse(BasinLoot.pool(true).contains(BasinLoot.PEARL));
        assertTrue(BasinLoot.pool(false, true).contains(BasinLoot.PEARL));
        assertEquals(30, BasinLoot.SLIME.cooldownTicks());
        assertEquals(10, BasinLoot.COBWEB.cooldownTicks());
        assertEquals(15, BasinLoot.pool(true).size());
        assertTrue(BasinLoot.pool(true).containsAll(BasinLoot.pool(false)));
        assertTrue(BasinLoot.pool(true).containsAll(List.of(BasinLoot.CLOCK, BasinLoot.TOTEM)));
        assertEquals(5, BasinLoot.SPAWN_INTERVAL);
        assertEquals(75, BasinLoot.CHANCE_PERCENT);
        assertEquals(10, BasinLoot.LIMIT);
    }

    @Test
    void bundledTemplateIsAnEmptyDraftAndConfiguredOriginsTranslateItemSpawns() throws Exception {
        try (var in = getClass().getResourceAsStream("/hotycodydusky/map.yml")) {
            var yaml =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(in), StandardCharsets.UTF_8));
            assertEquals(2, yaml.getInt("dont-edit-this.version"));
            assertFalse(yaml.getBoolean("prepare.published"));
            assertTrue(yaml.getBoolean("prepare.dirty"));
            assertFalse(yaml.getBoolean("prepare.world-built"));
            assertFalse(yaml.contains("scenery-template"));
            assertTrue(yaml.getList("item-spawns").isEmpty());
        }
        var points = List.of(new Vector(8.5, 3.5, 16.5), new Vector(26.5, 3.5, 32.5));
        var size = new Vector(50, 25, 50);
        var origins =
                List.of(
                        new Vector(-20, 60, -40),
                        new Vector(-20, 60, -140),
                        new Vector(100, 60, -140),
                        new Vector(100, 60, -40));
        Set<Vector> locations = new HashSet<>();
        for (Vector origin : origins) {
            for (Vector offset : points) {
                assertTrue(offset.isInAABB(new Vector(), size));
                assertTrue(locations.add(origin.clone().add(offset)));
            }
        }
        assertEquals(8, locations.size());
        assertTrue(locations.contains(new Vector(-11.5, 63.5, -23.5)));
        assertTrue(locations.contains(new Vector(6.5, 63.5, -7.5)));
    }
}

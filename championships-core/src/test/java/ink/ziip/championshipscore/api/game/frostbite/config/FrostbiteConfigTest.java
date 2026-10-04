package ink.ziip.championshipscore.api.game.frostbite.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

class FrostbiteConfigTest {
    @Test
    void acceptsCanonicalSpawnAndSupplyPoints() {
        Location spawn =
                FrostbiteConfig.parsePoint(
                        "frostbite_sample_a:1024.5:13:-2048.5:180:0", "frostbite_sample_a");
        assertEquals(1024.5, spawn.getX());
        assertEquals(13, spawn.getY());
        assertEquals(-2048.5, spawn.getZ());
        assertEquals(180F, spawn.getYaw());
        assertEquals(0F, spawn.getPitch());

        Location supply =
                FrostbiteConfig.parsePoint(
                        "frostbite_sample_b:150.5:124:850.5:0:0", "frostbite_sample_b");
        assertEquals(150.5, supply.getX());
        assertEquals(124, supply.getY());
        assertEquals(850.5, supply.getZ());
        assertEquals(0F, supply.getYaw());
        assertEquals(0F, supply.getPitch());
    }

    @Test
    void preservesNegativeOrientation() {
        Location spawn =
                FrostbiteConfig.parsePoint(
                        "frostbite_sample_b:100.5:124:900.5:-130:0", "frostbite_sample_b");
        assertEquals(100.5, spawn.getX());
        assertEquals(124, spawn.getY());
        assertEquals(900.5, spawn.getZ());
        assertEquals(-130F, spawn.getYaw());
    }

    @Test
    void acceptsTheEditorLocationFormatAndPreservesOrientation() {
        Location point =
                FrostbiteConfig.parsePoint(
                        "frostbite:78.5:91.0:36.5:90.135254:2.604332", "frostbite");
        assertEquals(78.5, point.getX());
        assertEquals(91.0, point.getY());
        assertEquals(36.5, point.getZ());
        assertEquals(90.135254F, point.getYaw());
        assertEquals(2.604332F, point.getPitch());
    }

    @Test
    void rejectsMalformedPointsAndInvalidValues() {
        for (String raw :
                new String[] {
                    null,
                    "",
                    "78.5 91.0",
                    "1024.5 13 -2048.5 180",
                    "78.5 91.0 36.5 0 0",
                    "NaN 91 36.5",
                    "78.5 Infinity 36.5",
                    "78.5 91 36.5 Infinity",
                    "78.5 91 36.5 invalid",
                    "other:78.5:91:36.5:0:0",
                    "frostbite:78.5:91:36.5:0",
                    "frostbite:NaN:91:36.5:0:0",
                    "frostbite:78.5:91:36.5:Infinity:0"
                }) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> FrostbiteConfig.parsePoint(raw, "frostbite"));
        }
    }
}

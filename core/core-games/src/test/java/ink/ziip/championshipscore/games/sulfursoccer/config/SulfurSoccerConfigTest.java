package ink.ziip.championshipscore.games.sulfursoccer.config;

import static ink.ziip.championshipscore.games.sulfursoccer.support.SulfurSoccerTestFixtures.config;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.location.VectorConfig;

import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;

class SulfurSoccerConfigTest {

    @Test
    void validatesFourSpawnsPerHalfWithoutLoadingBukkitWorld() throws Exception {
        assertDoesNotThrow(config()::validate);
    }

    @Test
    void rejectsWrongCountsDuplicatesWrongWorldAndCrossHalfSpawns() throws Exception {
        var config = config();
        for (List<?> values :
                List.of(
                        List.<String>of(),
                        List.of(
                                java.util.Map.of(
                                        "world", "soccer", "x", 4, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0)),
                        List.of(
                                java.util.Map.of(
                                        "world", "soccer", "x", 4, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 4, "y", 1, "z", 0, "yaw", 90,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 6, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 8, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0)),
                        List.of(
                                java.util.Map.of(
                                        "world", "other", "x", 4, "y", 1, "z", 0, "yaw", 0, "pitch",
                                        0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 6, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 8, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 10, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0)),
                        List.of(
                                java.util.Map.of(
                                        "world", "soccer", "x", -4, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 6, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 8, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0),
                                java.util.Map.of(
                                        "world", "soccer", "x", 10, "y", 1, "z", 0, "yaw", 0,
                                        "pitch", 0)))) {
            config.setRightSpawnPoints(LocationConfig.readList(values));
            assertThrows(IllegalArgumentException.class, config::validate);
        }
    }

    @Test
    void rejectsOverlappingHalvesWrongGoalsAndUnsafeKickoff() throws Exception {
        var config = config();
        config.setLeftAreaPos2(new Vector(0, 8, 10));
        assertThrows(IllegalArgumentException.class, config::validate);
        config = config();
        config.setRightGoalPos1(new Vector(-10, 0, -2));
        assertThrows(IllegalArgumentException.class, config::validate);
        config = config();
        config.setBallSpawnPoint(new Location(null, 19, 1, 0));
        assertThrows(IllegalArgumentException.class, config::validate);
        config = config();
        config.setSpectatorSpawnPoint(new Location(null, 0, 1, 0));
        assertThrows(IllegalArgumentException.class, config::validate);
    }

    @Test
    void rejectsMalformedCoordinatesAndInvalidMatchSettings() throws Exception {
        var config = config();
        for (Object raw :
                List.of(
                        "soccer:NaN:1:0:0:0",
                        "soccer:4:1:0:Infinity:0",
                        "soccer:4:1:0:0",
                        java.util.Map.of(
                                "world", "other", "x", 4, "y", 1, "z", 0, "yaw", 0, "pitch", 0)))
            assertThrows(IllegalArgumentException.class, () -> config.parseSpawn(raw));
        config.setGoalsToWin(0);
        assertThrows(IllegalArgumentException.class, config::validate);
        config.setGoalsToWin(5);
        config.setKickoffCountdown(61);
        assertThrows(IllegalArgumentException.class, config::validate);
    }

    @Test
    void publicationRejectsGoalsThatCannotSupportThreePenaltyDirections() throws Exception {
        var config = config();
        config.setRightGoalPos1(new Vector(18, 0, -1));
        config.setRightGoalPos2(new Vector(20, 3, 0));
        assertThrows(IllegalArgumentException.class, config::validate);
        config = config();
        config.setLeftGoalPos2(new Vector(-18, 1, 2));
        assertThrows(IllegalArgumentException.class, config::validate);
    }

    @Test
    void validatesIndependentAccentCoordinatesAndProtectsPitchAndFloor() throws Exception {
        var config = config();
        config.setRightTeamColorBlocks(List.of(new Vector(24, 0, -8)));
        config.setLeftTeamColorBlocks(List.of(new Vector(-24, 0, 8)));
        assertDoesNotThrow(config::validate);
        config.setLeftTeamColorBlocks(List.of(new Vector(24, 0, -8)));
        assertThrows(IllegalArgumentException.class, config::validate);
        config.setLeftTeamColorBlocks(List.of());
        for (List<?> blocks :
                List.of(
                        List.of(
                                java.util.Map.of("x", 24, "y", 0, "z", -8),
                                java.util.Map.of("x", 24, "y", 0, "z", -8)),
                        List.of(java.util.Map.of("x", 0, "y", 0, "z", 0)),
                        List.of(java.util.Map.of("x", 0, "y", -1, "z", 0)))) {
            config.setRightTeamColorBlocks(blocks.stream().map(VectorConfig::read).toList());
            assertThrows(IllegalArgumentException.class, config::validate);
        }
    }

    @Test
    void rejectsMalformedAndOutOfWorldAccentCoordinates() {
        for (String raw :
                new String[] {null, "", "1:2", "1.5:2:3", "0:NaN:0", "0:320:0", "30000000:88:0"})
            assertThrows(
                    IllegalArgumentException.class, () -> SulfurSoccerConfig.parseColorBlock(raw));
    }
}

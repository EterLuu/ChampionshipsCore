package ink.ziip.championshipscore.games.registry;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.laserbox.config.LaserBoxConfig;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

class FormalCapacityTest {
    private static final ConfiguredLocation FIRST = new ConfiguredLocation(null, 0, 70, 0, 0, 0);
    private static final ConfiguredLocation SECOND = new ConfiguredLocation(null, 50, 70, 0, 0, 0);

    private static List<ConfiguredLocation> points(int size) {
        return IntStream.range(0, size)
                .mapToObj(i -> new ConfiguredLocation(null, i, 70, 0, 0, 0))
                .toList();
    }

    @Test
    void twelveDistinctIslandsEvenWithDifferentRotation() throws Exception {
        for (var game : List.of(GameTypeEnum.SkyWars, GameTypeEnum.SkyBlockle)) {
            var c =
                    new SkyIslandConfig(
                            allocate(ink.ziip.championshipscore.support.TestPlugin.class),
                            game,
                            "area1");
            var points = new java.util.ArrayList<>(points(12));
            points.add(new ConfiguredLocation(null, 0, 70, 0, 45, 90));
            set(c, "teamSpawnPoints", points);
            var capacity = c.formalCapacity(1);
            assertTrue(capacity.fits(12, 4, 48));
            assertFalse(capacity.fits(13, 4, 52));
            assertFalse(capacity.fits(16, 4, 64));
        }
    }

    @Test
    void basesAndLanesUsePhysicalCounts() throws Exception {
        var mart = allocate(BuildMartConfig.class);
        set(mart, "baseCount", 12);
        assertEquals(12, mart.formalCapacity(1).maxTeams());
        var feast = allocate(CraftingFeastConfig.class);
        set(feast, "restaurants", 6);
        var robot = allocate(RobotConfig.class);
        set(robot, "lanes", 6);
        for (var c : List.of(feast, robot)) {
            assertEquals(3, c.formalCapacity(3).maxTeams());
            assertEquals(6, c.formalCapacity(8).maxTeams());
        }
        assertFalse(robot.formalCapacity(2).fits(2, 5, 7));
    }

    @Test
    void snowAndLaserUseRealSpawnLists() throws Exception {
        var conquest = allocate(ConquestConfig.class);
        set(conquest, "spawnPoints", points(16));
        assertTrue(conquest.formalCapacity(1).fits(16, 4, 64));
        assertFalse(conquest.formalCapacity(1).fits(16, 5, 64));
        var frost = allocate(FrostbiteConfig.class);
        set(frost, "spawnPoints", points(19));
        assertEquals(38, frost.formalCapacity(2).maxPlayers());
        var laser = allocate(LaserShowdownConfig.class);
        var section = new org.bukkit.configuration.file.YamlConfiguration();
        for (int i = 1; i <= 4; i++)
            section.set(
                    "area" + i,
                    IntStream.range(0, i == 2 ? 3 : 18)
                            .mapToObj(
                                    x ->
                                            java.util.Map.of(
                                                    "x", x, "y", 70, "z", 0, "yaw", 0, "pitch", 0))
                            .toList());
        set(laser, "playerSpawnPoints", section);
        assertEquals(36, laser.formalCapacity(List.of(0, 3)).maxPlayers());
        assertFalse(laser.formalCapacity(List.of(0, 1)).fits(4, 4, 16));
    }

    @Test
    void basinAndTowerCapsScaleOnlyWithSelectedArenas() throws Exception {
        for (var c : List.of(allocate(TNTRunConfig.class), allocate(HotyCodyDuskyConfig.class))) {
            set(c, "copies", 1);
            set(c, "copySpawn", FIRST);
            assertFalse(c.formalCapacity(4).fits(16, 4, 64));
            assertEquals(16, c.formalCapacity(1).maxPlayers());
            set(c, "copies", 4);
            assertTrue(c.formalCapacity(4).fits(16, 4, 64));
            set(c, "formalMaxPlayersPerArena", 8);
            assertEquals(16, c.formalCapacity(2).maxPlayers());
        }
    }

    @Test
    void pairedCopiesNeedTwoDistinctSidesAndEnoughEscapees() throws Exception {
        for (BaseGameConfig c :
                List.of(allocate(BattleBoxConfig.class), allocate(LaserBoxConfig.class))) {
            set(c, "copyCount", 8);
            set(c, "leftSpawnPoint", FIRST);
            assertFalse(c.formalCapacity(8).fits(16, 4, 64));
            set(c, "rightSpawnPoint", SECOND);
            assertFalse(c.formalCapacity(7).fits(15, 4, 60));
            assertTrue(c.formalCapacity(8).fits(16, 4, 64));
        }
        var tag = allocate(ParkourTagConfig.class);
        set(tag, "copyCount", 8);
        set(tag, "leftAreaChaserSpawnPoint", FIRST);
        set(tag, "rightAreaChaserSpawnPoint", SECOND);
        set(tag, "leftAreaEscapeeSpawnPoints", points(3));
        set(tag, "rightAreaEscapeeSpawnPoints", points(3));
        assertTrue(tag.formalCapacity(8).fits(16, 4, 64));
        assertFalse(tag.formalCapacity(8).fits(16, 5, 64));
    }

    @Test
    void finalsCheckBothSides() throws Exception {
        for (var c : List.of(allocate(SulfurSoccerConfig.class), allocate(DodgeboltConfig.class))) {
            set(c, "leftSpawnPoints", points(4));
            set(c, "rightSpawnPoints", points(3));
            assertFalse(c.formalCapacity(1).fits(2, 4, 7));
            assertTrue(c.formalCapacity(1).fits(2, 3, 6));
        }
        var dragon = allocate(DragonEggCarnivalConfig.class).formalCapacity(1);
        assertTrue(dragon.fits(2, 4, 8));
        assertFalse(dragon.fits(3, 4, 12));
    }

    @Test
    void courseStartsRegionDeckAndWorldRosters() throws Exception {
        var race = allocate(AceRaceConfig.class);
        var warrior = allocate(ParkourWarriorConfig.class);
        assertFalse(race.formalCapacity(1).fits(2, 1, 2));
        assertFalse(warrior.formalCapacity(1).fits(2, 1, 2));
        set(race, "startSpawnPoint", FIRST);
        set(warrior, "playerSpawnPoint", FIRST);
        assertTrue(race.formalCapacity(1).fits(16, 4, 64));
        assertTrue(warrior.formalCapacity(1).fits(16, 4, 64));
        var tg = allocate(TGTTOSConfig.class);
        set(tg, "playerSpawnAreaPos1", new Vector(0, 10, 0));
        set(tg, "playerSpawnAreaPos2", new Vector(7, 10, 7));
        assertEquals(64, tg.formalCapacity(1).maxPlayers());
        var raft = allocate(RiptideRushConfig.class);
        set(raft, "startPoint", FIRST);
        set(raft, "finishPoint", SECOND);
        set(raft, "raftWidth", 7);
        set(raft, "raftLength", 9);
        assertTrue(raft.formalCapacity(1).fits(16, 4, 64));
        assertFalse(allocate(BingoConfig.class).formalCapacity(1).fits(17, 4, 68));
        assertFalse(allocate(MineHuntConfig.class).formalCapacity(1).fits(3, 1, 3));
    }

    @Test
    void sparseSelectionsMustHaveDistinctPhysicalSpawns() throws Exception {
        for (var config :
                List.of(allocate(TNTRunConfig.class), allocate(HotyCodyDuskyConfig.class))) {
            set(config, "copies", 3);
            set(config, "spawnPoints", List.of(FIRST, SECOND, FIRST));
            assertEquals(32, config.formalCapacity(List.of(1, 2)).maxPlayers());
            assertEquals(0, config.formalCapacity(List.of(0, 2)).maxPlayers());
        }
    }
}

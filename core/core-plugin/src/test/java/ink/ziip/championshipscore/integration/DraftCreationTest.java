package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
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
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.games.sulfursoccer.config.SulfurSoccerConfig;
import ink.ziip.championshipscore.games.tgttos.config.TGTTOSConfig;
import ink.ziip.championshipscore.games.tntrun.config.TNTRunConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

class DraftCreationTest {
    @TempDir Path folder;

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void eachMapCreatesOneCompleteDraftAndRefusesToReplaceIt(GameTypeEnum game) throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        var logger = Logger.getAnonymousLogger();
        logger.setFilter(
                record -> {
                    if (record.getLevel().intValue() >= Level.WARNING.intValue())
                        fail(record.getMessage());
                    return false;
                });
        set(plugin, "logger", logger);
        var draft = config(plugin, game);
        assertTrue(draft.createDraft(folder, game == GameTypeEnum.Bingo ? null : ""));
        var file = folder.resolve(draft.getFileName());
        var original = Files.readAllBytes(file);
        assertFalse(config(plugin, game).createDraft(folder, "other-world"));
        assertArrayEquals(original, Files.readAllBytes(file));
        var loaded = config(plugin, game);
        assertTrue(loaded.initializeConfigurationChecked(folder));
        assertEquals("custom", loaded.getAreaName());
        assertTrue(loaded.isPrepareDirty());
        assertFalse(loaded.isPreparePublished());
        assertFalse(loaded.isPrepareWorldBuilt());
        assertEquals(0, loaded.getPrepareRevision());
        assertNull(loaded.getPreparePublishedAt());
        assertEquals("", loaded.getConfiguredWorld());
        if (loaded instanceof BuildMartConfig build) assertTrue(build.isRowLayout());
    }

    @Test
    void publishedMapsStillReportMissingSetupFields() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var errors = new java.util.ArrayList<String>();
        var logger = Logger.getAnonymousLogger();
        logger.setFilter(
                record -> {
                    if (record.getLevel() == Level.SEVERE) errors.add(record.getMessage());
                    return false;
                });
        set(plugin, "logger", logger);
        var config = new TGTTOSConfig(plugin, "published");
        var document = BundledYaml.load("tgttos/area.yml");
        document.set("prepare.published", true);
        config.loadFromConfiguration(document);
        for (var key : java.util.List.of("area-pos1", "spectator-spawn-point", "area-type"))
            assertTrue(errors.stream().anyMatch(line -> line.contains(key)), errors::toString);
    }

    private BaseGameConfig config(ChampionshipsCore plugin, GameTypeEnum game) {
        return switch (game) {
            case AceRace -> new AceRaceConfig(plugin, "custom");
            case BattleBox -> new BattleBoxConfig(plugin, "custom");
            case Bingo -> new BingoConfig(plugin, "custom");
            case BuildMart -> new BuildMartConfig(plugin, "custom");
            case CraftingFeast -> new CraftingFeastConfig(plugin, "custom");
            case DragonEggCarnival -> new DragonEggCarnivalConfig(plugin, "custom");
            case Dodgebolt -> new DodgeboltConfig(plugin, "custom");
            case FrostbiteFrenzy -> new FrostbiteConfig(plugin, "custom");
            case FrostbiteConquest -> new ConquestConfig(plugin, "custom");
            case HotyCodyDusky -> new HotyCodyDuskyConfig(plugin, "custom");
            case IAmNotARobot -> new RobotConfig(plugin, "custom");
            case LaserBox -> new LaserBoxConfig(plugin, "custom");
            case LaserShowdown -> new LaserShowdownConfig(plugin, "custom");
            case ParkourTag -> new ParkourTagConfig(plugin, "custom");
            case ParkourWarrior -> new ParkourWarriorConfig(plugin, "custom");
            case RiptideRush -> new RiptideRushConfig(plugin, "custom");
            case SkyWars, SkyBlockle -> new SkyIslandConfig(plugin, game, "custom");
            case SulfurSoccer -> new SulfurSoccerConfig(plugin, "custom");
            case TGTTOS -> new TGTTOSConfig(plugin, "custom");
            case TNTRun -> new TNTRunConfig(plugin, "custom");
        };
    }
}

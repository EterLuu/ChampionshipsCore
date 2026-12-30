package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.TemplateConfigNormalizer;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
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
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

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

    @Test
    void generatedWorldDefinitionsHaveNoStaticMapResource() throws Exception {
        assertNull(getClass().getResource("/minehunt/map.yml"));
        assertNull(getClass().getResource("/bingo/map.yml"));
        var plugin = allocate(TestPlugin.class);
        assertEquals(
                0,
                new ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig(plugin, null)
                        .getTimer());
        assertEquals(900, new BingoConfig(plugin, "bingo").getTimer());
    }

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"MineHunt", "Bingo"},
            mode = EnumSource.Mode.EXCLUDE)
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
        var loaded = config(plugin, game);
        {
            var store = new MapTemplateStore(folder);
            var id = new MapTemplateId(game, "custom");
            var file = store.draftConfigFile(id);
            var assets = store.draftAssetsDir(id);
            assertTrue(draft.createTemplateDraft(file, assets));
            assertFalse(draft.getConfiguration().contains("world-name"));

            assertFalse(Files.exists(folder.resolve(draft.getFileName())));
            assertEquals(java.util.List.of("custom"), store.listMaps(game));
            var original = Files.readAllBytes(file);
            assertFalse(config(plugin, game).createTemplateDraft(file, assets));
            assertArrayEquals(original, Files.readAllBytes(file));
            var active = store.activeDefinition(id);
            assertTrue(
                    loaded.initializeTemplateConfiguration(
                            active.configFile(), active.assetsDir()));
            assertEquals(assets.toFile(), loaded.mapAssetsDir());
        }
        assertEquals("custom", loaded.getAreaName());
        assertTrue(loaded.isPrepareDirty());
        assertFalse(loaded.isPreparePublished());
        assertFalse(loaded.isPrepareWorldBuilt());
        assertEquals(0, loaded.getPrepareRevision());
        assertNull(loaded.getPreparePublishedAt());
        assertEquals("", loaded.runtimeWorldName());
        if (loaded instanceof BuildMartConfig build) assertTrue(build.isRowLayout());
    }

    @Test
    void worldGamesArePublishedWithoutDraftFiles() throws Exception {
        var plugin = allocate(TestPlugin.class);
        for (var config :
                java.util.List.of(
                        new BingoConfig(plugin, "bingo"),
                        new ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig(
                                plugin, null))) {
            assertTrue(config.isPrepareReady());
            assertTrue(config.initializeConfigurationChecked(folder));
            assertNull(config.configFile());
            assertFalse(
                    config.createTemplateDraft(
                            folder.resolve("map.yml"), folder.resolve("assets")));
            assertFalse(config.saveOptions());
        }
        assertFalse(Files.exists(folder.resolve("games")));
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
        var document = BundledYaml.load("tgttos/map.yml");
        document.set("prepare.published", true);
        config.loadFromConfiguration(document);
        for (var key : java.util.List.of("bounds.min", "spawns.spectator", "area-type"))
            assertTrue(errors.stream().anyMatch(line -> line.contains(key)), errors::toString);
    }

    private BaseGameConfig config(RuntimePlugin plugin, GameTypeEnum game) {
        return switch (game) {
            case AceRace -> new AceRaceConfig(plugin, "custom");
            case BattleBox -> new BattleBoxConfig(plugin, "custom");
            case MineHunt ->
                    throw new IllegalArgumentException("No persistent MineHunt map drafts");
            case Bingo -> new BingoConfig(plugin, "custom");
            case BuildMart -> new BuildMartConfig(plugin, "custom");
            case CraftingFeast -> new CraftingFeastConfig(plugin, "custom");
            case DragonEggCarnival -> new DragonEggCarnivalConfig(plugin, "custom");
            case Dodgebolt -> new DodgeboltConfig(plugin, "custom");
            case FrostbiteShowdown -> new FrostbiteConfig(plugin, "custom");
            case FrostHunter -> new FrostHunterConfig(plugin, "custom");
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

    @ParameterizedTest
    @EnumSource(
            value = GameTypeEnum.class,
            names = {"MineHunt", "Bingo"},
            mode = EnumSource.Mode.EXCLUDE)
    void canonicalMapsLoadAndRoundTripWithoutRewritingTheirSource(GameTypeEnum game)
            throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "dataFolder", folder.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        set(plugin, "logger", Logger.getAnonymousLogger());
        var map = config(plugin, game);
        var slug = MapTemplateId.gameDirectory(game);
        assertEquals(slug + "/map.yml", map.getResourceName());
        assertEquals("games/" + slug + "/", map.getFolderName());
        assertEquals(2, map.getLatestVersion());
        var yaml = BundledYaml.load(map.getResourceName());
        yaml.set("timer", 985);
        yaml.createSection(
                "spawns.spectator", java.util.Map.of("x", 5, "y", 6, "z", 7, "yaw", 8, "pitch", 9));
        if (yaml.isSet("bounds")) {
            yaml.createSection("bounds.min", java.util.Map.of("x", 1, "y", 2, "z", 3));
            yaml.createSection("bounds.max", java.util.Map.of("x", 11, "y", 12, "z", 13));
        }
        if (game == GameTypeEnum.LaserShowdown)
            for (int i = 1; i <= 4; i++)
                yaml.set(
                        "player-spawn-points.area" + i,
                        java.util.List.of(
                                java.util.Map.of("x", i, "y", 2, "z", 3, "yaw", 0, "pitch", 0)));
        if (game == GameTypeEnum.FrostbiteShowdown) yaml.set("replication.spacing", 320);
        Path file = folder.resolve("map.yml");
        Files.createDirectories(file.getParent());
        yaml.save(file.toFile());
        var original = Files.readString(file);
        var bounds = TemplateGeometry.bounds(game, yaml);
        assertTrue(map.initializeTemplateConfiguration(file, folder.resolve("assets")));
        assertEquals(original, Files.readString(file));
        assertEquals(985, map.getTimer());
        assertEquals(5, map.getSpectatorSpawnPoint().getBlockX());
        assertEquals(2, map.getConfiguration().getInt("dont-edit-this.version"));
        if (map instanceof LaserShowdownConfig laser) {
            assertFalse(laser.hasCopyLayout());
            assertEquals(1, laser.getAreaPos1().getBlockX());
            assertEquals(13, laser.getAreaPos2().getBlockZ());
            assertEquals(4, laser.arenaSpawns().size());
        }
        if (map instanceof FrostbiteConfig frost)
            assertEquals(331, frost.getAreaPos2().getBlockX());
        map.restoreRuntimeConfiguration(original);
        assertEquals(bounds, TemplateGeometry.bounds(game, map.getConfiguration()));
        assertTrue(map.saveOptions());
        assertFalse(Files.readString(file).contains("==:"));
        var saved =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile());
        assertFalse(TemplateConfigNormalizer.normalizeMapYaml(game, saved, null));
        assertEquals(bounds, TemplateGeometry.bounds(game, saved));
        saved.set("dont-edit-this.version", 3);
        assertThrows(
                IllegalArgumentException.class,
                () -> map.restoreRuntimeConfiguration(saved.saveToString()));
        assertEquals(985, map.getTimer());
    }

    @Test
    void corruptHeadersCannotBeRepairedByLegacyFields() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(plugin, "classLoader", getClass().getClassLoader());
        var map = new BattleBoxConfig(plugin, "example");
        var yaml = BundledYaml.load("battlebox/map.yml");
        yaml.set("copy-count", 4);
        for (Object header : java.util.Arrays.asList(null, 0, -1, 9, 99, 1.5, "1")) {
            yaml.set("dont-edit-this.version", header);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> map.restoreRuntimeConfiguration(yaml.saveToString()));
        }
        yaml.set("copy-count", null);
        yaml.set("dont-edit-this.version", 3);
        var file = folder.resolve("map.yml");
        yaml.save(file.toFile());
        assertFalse(map.initializeTemplateConfiguration(file, folder.resolve("assets")));
    }

    @Test
    void eachGameInheritsItsOwnDurationAndKeepsMapOverrides() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var manager = new ConfigurationManager(plugin);
        set(plugin, "configurationManager", manager);
        var games = BundledYaml.load("games.yml");
        for (var game : GameTypeEnum.values()) {
            if (!ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(
                    game)) continue;
            var key =
                    switch (game) {
                        case CraftingFeast -> "default-service-seconds";
                        case FrostbiteConquest -> "round-limit-seconds";
                        case SulfurSoccer -> "regulation-seconds";
                        case DragonEggCarnival -> "default-round-timer";
                        default -> "default-timer";
                    };
            games.set("games." + game.configurationName() + ".rules." + key, 801 + game.ordinal());
        }
        games.set("games.AceRace.rules.default-laps", 6);
        games.set("games.SulfurSoccer.rules.default-goals-to-win", 8);
        games.set("games.CraftingFeast.scoring.default-vip-bonus-percent", 72);
        manager.getGamesConfig().loadFromConfiguration(games);
        for (var game : GameTypeEnum.values()) {
            if (!ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(
                    game)) continue;
            var map = config(plugin, game);
            assertEquals(801 + game.ordinal(), map.getTimer(), game.name());
            map.setTimer(987);
            assertEquals(987, map.getTimer());
            map.setTimer(null);
            assertEquals(801 + game.ordinal(), map.getTimer());
        }
        var ace = new AceRaceConfig(plugin, "race");
        var view = ace.runtimeView("a", 0, 0);
        assertEquals(6, ace.getLaps());
        ace.setLaps(4);
        assertEquals(4, ace.getLaps());
        assertEquals(8, new SulfurSoccerConfig(plugin, "arena").getGoalsToWin());
        assertEquals(72, new CraftingFeastConfig(plugin, "restaurant").getVipBonusPercent());
        games.set("games.AceRace.rules.default-timer", 432);
        manager.getGamesConfig().loadFromConfiguration(games);
        assertEquals(432, ace.getTimer());
        assertEquals(801 + GameTypeEnum.AceRace.ordinal(), view.getTimer());
    }
}

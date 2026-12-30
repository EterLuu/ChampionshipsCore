package ink.ziip.championshipscore;

import static ink.ziip.championshipscore.core.world.template.TemplateWorldFixture.ACCEPT;
import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.core.world.blueprint.BinaryBlueprintCodec;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class GameManagerStartupTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void realManagersRegisterDefinitionsAndBinaryOrdersBeforeTheFirstTick(
            boolean lazy, @TempDir Path root) throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var records = new ArrayList<LogRecord>();
        var logger = Logger.getAnonymousLogger();
        logger.setFilter(
                record -> {
                    records.add(record);
                    return false;
                });
        set(plugin, "logger", logger);
        set(plugin, "loaded", true);
        set(plugin, "isEnabled", true);
        set(plugin, "dataFolder", root.toFile());
        set(plugin, "classLoader", getClass().getClassLoader());
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            assertEquals(
                                    "runTaskTimer",
                                    m.getName(),
                                    "Only the recurring menu refresh is expected");
                            return null;
                        });
        var plugins = proxy(PluginManager.class, (p, m, a) -> null);
        var stone =
                proxy(
                        BlockData.class,
                        (p, m, a) -> m.getName().equals("getMaterial") ? Material.STONE : null);
        var server =
                proxy(
                        Server.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getScheduler" -> scheduler;
                                    case "getPluginManager" -> plugins;
                                    case "getOnlinePlayers" -> List.of();
                                    case "getWorld" -> null;
                                    case "isPrimaryThread" -> true;
                                    case "createBlockData" -> stone;
                                    default -> throw new AssertionError(m.getName());
                                });
        set(plugin, "server", server);
        var bukkit = field(Bukkit.class, "server");
        var previous = bukkit.get(null);
        try {
            bukkit.set(null, server);
            set(plugin, "worldManager", new WorldManager(plugin));
            var config = new ConfigurationManager(plugin);
            var document = BundledYaml.load("config.yml");
            var catalog = BundledYaml.load("games.yml");
            var enabled =
                    List.of(
                            GameTypeEnum.SkyWars,
                            GameTypeEnum.FrostbiteConquest,
                            GameTypeEnum.FrostHunter,
                            GameTypeEnum.BuildMart,
                            GameTypeEnum.IAmNotARobot);
            for (var game : GameTypeEnum.values())
                catalog.set(
                        "games." + game.configurationName() + ".enabled", enabled.contains(game));
            config.getGamesConfig().loadFromConfiguration(catalog);
            document.set("world-virtualization.lazy-arena-loading", lazy);
            config.getCCConfig().loadFromConfiguration(document);
            set(plugin, "configurationManager", config);
            var games = new GameManager(plugin, GameModule::createAll);
            set(plugin, "gameManager", games);
            var island = new SkyIslandConfig(plugin, GameTypeEnum.SkyWars, "island");
            var store = plugin.getWorldManager().templates();
            var id = new MapTemplateId(GameTypeEnum.SkyWars, "island");
            assertTrue(
                    island.createTemplateDraft(
                            store.draftConfigFile(id),
                            store.draftAssetsDir(id),
                            lazy ? "island" : ""));
            if (lazy) {
                var source = Files.createDirectories(root.resolve("source"));
                island.setAreaPos1(new Vector(-10, 0, -10));
                island.setAreaPos2(new Vector(10, 100, 10));
                island.setBoundaryCenterPoint(new Location(null, 0, 64, 0));
                island.setSpectatorSpawnPoint(new Location(null, 0, 80, 0));
                assertTrue(island.markPreparePublished());
                store.publishRevision(
                        id,
                        source,
                        island.configFile(),
                        null,
                        TemplateConsumptionMode.CONSUMABLE,
                        World.Environment.NORMAL,
                        0,
                        0,
                        null,
                        ACCEPT);
            }
            var hunt = new MapTemplateId(GameTypeEnum.FrostHunter, "hunt");
            assertTrue(
                    new FrostHunterConfig(plugin, "hunt")
                            .createTemplateDraft(
                                    store.draftConfigFile(hunt), store.draftAssetsDir(hunt), ""));
            var fort = new MapTemplateId(GameTypeEnum.FrostbiteConquest, "fort");
            assertTrue(
                    new ConquestConfig(plugin, "fort")
                            .createTemplateDraft(
                                    store.draftConfigFile(fort), store.draftAssetsDir(fort), ""));
            Files.writeString(
                    Files.createDirectories(root.resolve("skywars")).resolve("ignored.yml"),
                    "name: ignored");
            var pool = Files.createDirectories(plugin.paths().buildMartBlueprintsDir());
            BinaryBlueprintCodec.write(
                    pool.resolve("tower.ccbp"),
                    new BinaryBlueprintCodec.Blueprint(
                            "Tower",
                            2,
                            List.of(new BinaryBlueprintCodec.Block(0, 0, 0, "minecraft:stone"))));

            var verification = new MapTemplateId(GameTypeEnum.IAmNotARobot, "trial");
            var robot = new RobotConfig(plugin, verification.map());
            assertTrue(
                    robot.createTemplateDraft(
                            store.draftConfigFile(verification),
                            store.draftAssetsDir(verification),
                            "robot_trial"));
            assertTrue(robot.markPrepareWorldBuilt());
            assertTrue(robot.markPreparePublished());
            store.publishRevision(
                    verification,
                    Files.createDirectory(root.resolve("course")),
                    robot.configFile(),
                    null,
                    TemplateConsumptionMode.defaultFor(verification.game()),
                    World.Environment.NORMAL,
                    0,
                    0,
                    null,
                    ACCEPT);
            games.load();

            var course =
                    games.manager(GameModule.I_AM_NOT_A_ROBOT).getMapConfig(verification.map());
            assertEquals(store.revisionConfigFile(verification, 1), course.configFile());
            assertEquals(store.revisionAssetsDir(verification, 1), course.mapAssetsDir().toPath());
            assertFalse(Files.exists(root.resolve("iamnotarobot")));
            for (var suffix : List.of("", "-flat", "-joint", "-slider", "-warehouse")) {
                var name = "trial" + suffix + ".nbt";
                try (var resource = plugin.getResource("iamnotarobot/" + name)) {
                    assertArrayEquals(
                            resource.readAllBytes(),
                            Files.readAllBytes(plugin.paths().robotStructuresDir().resolve(name)));
                }
            }

            var hunters = games.manager(GameModule.FROST_HUNTER);
            assertEquals(store.activeConfigFile(hunt), hunters.getMapConfig("hunt").configFile());
            assertEquals(180, hunters.getMapConfig("hunt").getTimer());
            assertNotNull(games.manager(GameModule.SKY_WARS).getMapConfig("island"));
            assertNull(games.manager(GameModule.SKY_WARS).getMapConfig("ignored"));
            assertEquals(
                    store.activeConfigFile(id),
                    games.manager(GameModule.SKY_WARS).getMapConfig("island").configFile());
            assertNotNull(games.manager(GameModule.FROSTBITE_CONQUEST).getMapConfig("fort"));
            assertNotNull(games.manager(GameModule.BUILD_MART).getOrderPool().byId("tower"));
            assertTrue(games.whenInitialMapsLoaded().toCompletableFuture().isDone());
            var lines = records.stream().map(LogRecord::getMessage).toList();
            assertTrue(
                    records.stream()
                            .noneMatch(
                                    record ->
                                            record.getLevel().intValue()
                                                    >= Level.WARNING.intValue()),
                    lines::toString);
            assertTrue(
                    lines.stream()
                            .noneMatch(line -> line.contains("- -") || line.contains("END ·")),
                    lines::toString);
            assertEquals(1, lines.stream().filter(line -> line.startsWith("[BuildMart] ")).count());
            var summaries =
                    lines.stream().filter(line -> line.startsWith("[GameManager] ")).toList();
            assertEquals(1, summaries.size(), lines::toString);
            assertTrue(
                    summaries
                            .getFirst()
                            .contains(
                                    "启用=5 停用="
                                            + (GameTypeEnum.values().length - 5)
                                            + (lazy
                                                    ? " | 就绪地图=2 草稿或待配置=2 | 挂载=LAZY"
                                                    : " | 就绪地图=1 草稿或待配置=3 | 挂载=EAGER")
                                            + " 已加载场地世界=0"),
                    lines::toString);
        } finally {
            bukkit.set(null, previous);
        }
    }
}

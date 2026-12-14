package ink.ziip.championshipscore;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.core.world.blueprint.BinaryBlueprintCodec;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.skyisland.config.SkyIslandConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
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
            document.set("lobby.location.world", null);
            document.set("enabled-games", List.of("SkyWars", "frostbite-conquest", "BuildMart"));
            document.set("world-virtualization.lazy-arena-loading", lazy);
            config.getCCConfig().loadFromConfiguration(document);
            set(plugin, "configurationManager", config);
            var games = new GameManager(plugin, GameModule::createAll);
            set(plugin, "gameManager", games);
            var island = new SkyIslandConfig(plugin, GameTypeEnum.SkyWars, "island");
            assertTrue(island.createDraft(root, lazy ? "island" : ""));
            if (lazy) {
                Files.createDirectories(root.resolve("maps/island"));
                island.setAreaPos1(new Vector(-10, 0, -10));
                island.setAreaPos2(new Vector(10, 100, 10));
                island.setBoundaryCenterPoint(new Location(null, 0, 64, 0));
                island.setSpectatorSpawnPoint(new Location(null, 0, 80, 0));
                assertTrue(island.markPreparePublished());
            }
            assertTrue(new ConquestConfig(plugin, "fort").createDraft(root, ""));
            var pool = Files.createDirectories(root.resolve("buildmart/blueprints"));
            BinaryBlueprintCodec.write(
                    pool.resolve("tower.ccbp"),
                    new BinaryBlueprintCodec.Blueprint(
                            "Tower",
                            2,
                            List.of(new BinaryBlueprintCodec.Block(0, 0, 0, "minecraft:stone"))));

            games.load();

            assertNotNull(games.manager(GameModule.SKY_WARS).getMapConfig("island"));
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
                                    "启用=3 停用="
                                            + (GameTypeEnum.values().length - 3)
                                            + (lazy
                                                    ? " | 就绪地图=1 草稿或待配置=1 | 挂载=LAZY"
                                                    : " | 就绪地图=0 草稿或待配置=2 | 挂载=EAGER")
                                            + " 已加载场地世界=0"),
                    lines::toString);
        } finally {
            bukkit.set(null, previous);
        }
    }
}

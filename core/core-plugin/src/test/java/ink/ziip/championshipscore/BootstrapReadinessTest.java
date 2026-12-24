package ink.ziip.championshipscore;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.manager.ConfigurationManager;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.listener.BootstrapAdmissionGate;
import ink.ziip.championshipscore.core.listener.ListenerManager;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.games.bingo.BingoManager;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.Server;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class BootstrapReadinessTest {
    private final LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<LogRecord> logs = new LinkedBlockingQueue<>();
    private final CompletableFuture<Void> maps = new CompletableFuture<>();
    private final CompletableFuture<Void> redis = new CompletableFuture<>();
    private final CompletableFuture<Void> activation = new CompletableFuture<>();
    private ChampionshipsCore plugin;
    private BootstrapAdmissionGate gate;

    private void start(boolean enabled, Duration timeout) throws Exception {
        CCConfig.REDIS_ENABLED = enabled;
        CCConfig.BINGO_EXECUTION_MODE = enabled ? "REMOTE" : "LOCAL";
        CCConfig.MODE = "EVENT";
        plugin = allocate(ChampionshipsCore.class);
        var services = new CoreServices(plugin, timeout);
        set(plugin, "services", services);
        set(plugin, "isEnabled", true);
        set(plugin, "teamManager", allocate(TeamManager.class));
        set(plugin.getTeamManager(), "cachedTeams", new java.util.concurrent.ConcurrentHashMap<>());
        set(plugin, "configurationManager", new ConfigurationManager(plugin));
        set(plugin, "pendingNameChanges", new ArrayList<>());
        gate = new BootstrapAdmissionGate(plugin::isBootstrapReady);
        set(plugin, "admissionGate", gate);
        var logger = Logger.getAnonymousLogger();
        logger.setFilter(
                record -> {
                    logs.add(record);
                    return false;
                });
        set(plugin, "logger", logger);
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            assertEquals("runTask", m.getName());
                            main.add((Runnable) a[1]);
                            return null;
                        });
        set(
                plugin,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> m.getName().equals("getScheduler") ? scheduler : null));

        var games = allocate(GameManager.class);
        set(games, "initialMaps", maps);
        set(games, "areaManagers", Map.of(GameTypeEnum.Bingo, new BingoManager(plugin)));
        set(plugin, "gameManager", games);
        var connection = new RedisManager(plugin);
        set(connection, "readyFuture", redis);
        set(plugin, "redisManager", connection);
        var remote = new RemoteWorldManager(plugin);
        set(remote, "initialActivation", activation);
        set(plugin, "remoteWorldManager", remote);

        // Replace external services at the graph boundary, retaining production admission and
        // scheduling.
        var graph = (LifecycleGraph) field(CoreServices.class, "graph").get(services);
        graph.register(
                ListenerManager.class,
                () -> {
                    if (!enabled) remote.load();
                },
                () -> {});
        set(plugin, "loaded", true);
        plugin.finishManagerBootstrap(plugin.getBootstrapGeneration(), System.nanoTime());
        assertDenied();
    }

    private AsyncPlayerPreLoginEvent.Result login() {
        var event =
                new AsyncPlayerPreLoginEvent(
                        "Player", InetAddress.getLoopbackAddress(), UUID.randomUUID(), false, null);
        gate.onPreLogin(event);
        return event.getLoginResult();
    }

    private void assertDenied() {
        assertTrue(plugin.isLoaded());
        assertNotNull(plugin.getTeamManager());
        assertFalse(plugin.isBootstrapReady());
        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, login());
        assertTrue(logs.stream().noneMatch(record -> record.getMessage().contains("加载完成")));
    }

    private void finish() throws Exception {
        var callback = main.poll(3, TimeUnit.SECONDS);
        assertNotNull(callback);
        assertDenied();
        callback.run();
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, login());
        assertTrue(main.isEmpty());
        var messages = logs.stream().map(LogRecord::getMessage).toList();
        assertEquals(1, messages.stream().filter(line -> line.contains("加载完成")).count());
        assertTrue(
                messages.getLast().matches("\\[Bootstrap] 启动 \\| 加载完成 \\| 模式=EVENT 总耗时=[0-9]+ms"),
                messages::toString);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void eachInputCanHoldAdmissionUntilTheNextMainThreadCallback(int last) throws Exception {
        start(true, Duration.ofSeconds(10));
        var inputs = List.of(maps, redis, activation);
        for (int i = 0; i < inputs.size(); i++) if (i != last) inputs.get(i).complete(null);
        assertDenied();
        assertTrue(main.isEmpty());
        assertEquals(
                "Remote world control plane ready, worker=bingo-1",
                MessageConfig.logText("logs.transport.world.ready", "bingo-1"));
        inputs.get(last).complete(null);
        finish();
        assertEquals(1, logs.size());
    }

    @Test
    void transportTimeoutDoesNotTimeOutMapsOrCancelRedisRetries() throws Exception {
        start(true, Duration.ofMillis(20));
        var warning = logs.poll(3, TimeUnit.SECONDS);
        assertNotNull(warning);
        assertEquals(Level.WARNING, warning.getLevel());
        assertTrue(warning.getMessage().startsWith("[Bootstrap] "));
        assertTrue(warning.getMessage().contains("TimeoutException"));
        assertFalse(redis.isDone());
        assertFalse(activation.isDone());
        assertDenied();
        assertTrue(main.isEmpty());
        maps.complete(null);
        finish();
        redis.complete(null);
        activation.complete(null);
        assertTrue(main.isEmpty());
        assertEquals(1, logs.size());
    }

    @Test
    void disabledTransportIsANoOpAndOldCallbacksCannotOpenANewGeneration() throws Exception {
        start(false, Duration.ofSeconds(10));
        assertTrue(activation.isDone());
        maps.complete(null);
        assertFalse(redis.isDone());
        var obsolete = main.remove();
        set(plugin, "bootstrapGeneration", plugin.getBootstrapGeneration() + 1);
        obsolete.run();
        assertDenied();
        assertTrue(logs.isEmpty());
    }

    @Test
    void badFormalPoolWarnsOnceAndStillOpensTheAdmissionGate() throws Exception {
        start(false, Duration.ofSeconds(10));
        var games = BundledYaml.load("games.yml");
        games.set("games.SkyWars.formal-maps", List.of("missing_islands"));
        plugin.getConfigurationManager().getGamesConfig().loadFromConfiguration(games);
        maps.complete(null);
        finish();
        assertEquals(
                1,
                logs.stream()
                        .filter(
                                line ->
                                        line.getLevel() == Level.WARNING
                                                && line.getMessage()
                                                        .contains(
                                                                "SkyWars/missing_islands missing"))
                        .count());
    }
}

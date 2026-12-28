package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.MapPreparation;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.*;

import java.util.*;
import java.util.concurrent.CompletableFuture;

class ParticipantHandoffTest {
    private final UUID id = UUID.randomUUID();
    private final ParticipantRegistry registry = new ParticipantRegistry();
    private final List<Runnable> queued = new ArrayList<>();
    private final List<Integer> teleports = new ArrayList<>();
    private final List<Boolean> callbacks = new ArrayList<>();
    private Object previousServer;
    private Player online;
    private World world;
    private GameManager games;
    private SpectatorManager spectators;

    private static final class RetainingArena extends TestArena {
        private RetainingArena() {
            super(null, null);
        }

        @Override
        public boolean retainsParticipantSpectatorsForNextRound() {
            return true;
        }
    }

    private RetainingArena first, second;
    private GameExecutionContext context;

    @BeforeEach
    void setUp() throws Exception {
        previousServer = field(Bukkit.class, "server").get(null);
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, args) -> {
                            if (m.getName().equals("runTask")) {
                                queued.add((Runnable) args[1]);
                                return null;
                            }
                            throw new AssertionError(m.getName());
                        });
        var server =
                proxy(
                        Server.class,
                        (p, m, args) ->
                                switch (m.getName()) {
                                    case "getPlayer" -> id.equals(args[0]) ? online : null;
                                    case "getScheduler" -> scheduler;
                                    case "isPrimaryThread" -> true;
                                    default -> throw new AssertionError(m.getName());
                                });
        field(Bukkit.class, "server").set(null, server);
        world =
                proxy(
                        World.class,
                        (p, m, args) ->
                                switch (m.getName()) {
                                    case "getChunkAtAsync" ->
                                            CompletableFuture.completedFuture(
                                                    org.mockito.Mockito.mock(Chunk.class));
                                    case "getName" -> "course";
                                    case "hashCode" -> System.identityHashCode(p);
                                    case "equals" -> p == args[0];
                                    default -> throw new AssertionError(m.getName());
                                });
        var plugin = allocate(TestPlugin.class);
        set(plugin, "server", server);
        set(plugin, "isEnabled", true);
        games = allocate(GameManager.class);
        set(plugin, "gameManager", games);
        set(plugin, "prepareSessionManager", org.mockito.Mockito.mock(MapPreparation.class));
        set(plugin, "visibilityManager", new PlayerVisibilityManager(plugin));
        set(games, "plugin", plugin);
        set(games, "participants", registry);
        spectators = new SpectatorManager(plugin, games);
        set(games, "spectatorManager", spectators);
        set(spectators, "loaded", true);
        context = ParticipantFixture.registerEvent(plugin, GameTypeEnum.RiptideRush);
        first = allocate(RetainingArena.class);
        second = allocate(RetainingArena.class);
        for (var area : List.of(first, second)) {
            set(area, "plugin", plugin);
            set(area, "gameTypeEnum", GameTypeEnum.RiptideRush);
            set(area, "gameConfig", org.mockito.Mockito.mock(BaseGameConfig.class));
            gameMode(area, GameRunMode.EVENT);
            area.applyExecutionContext(context);
            var session =
                    new MultiTeamMatchSession<>(
                            InstanceFixture.request(area, List.of(), List.of(id)));
            set(area, "activeSession", session);
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        field(Bukkit.class, "server").set(null, previousServer);
    }

    @Test
    void offlineHandoffDropsTheOldPresentationBeforeReconnect() throws Exception {
        hold(first);
        var active = games.admission().claimStart(second, List.of(), false, context);
        assertSame(first, active.previous(id));
        assertSame(second, games.getBasePlayerArea(id));
        assertNull(spectators.areaOf(id));
        assertFalse(spectators.isGameSpectator(id));
        online = connection();
        spectators.beforeParticipantJoin(online, second);
        installSession(second);
        spectators.onAreaReleased(first);
        assertTrue(spectators.isExcludedFromGameplay(id));
        assertSame(second, spectators.areaOf(id));
        online = null;
        registry.release(active, ParticipantRegistry.Exit.NEXT_ROUND);
        games.admission().claimStart(first, List.of(), false, context);
        assertNull(spectators.areaOf(id));
        assertSame(first, games.getBasePlayerArea(id));
    }

    @Test
    void newRoundTakesOverOnlinePresentationAndInvalidatesOldTeleport() throws Exception {
        online = connection();
        hold(first);
        request(first, 1);
        games.admission().claimStart(second, List.of(), false, context);
        spectators.onAreaReleased(first);
        spectators.onAreaReleased(second);
        assertTrue(spectators.isGameSpectator(id));
        assertSame(second, spectators.areaOf(id));
        request(second, 2);
        drain();
        assertEquals(List.of(2), teleports);
        online = null;
        games.releaseInstanceParticipants(second);
        assertFalse(spectators.isGameSpectator(id));
        assertNull(spectators.areaOf(id));
    }

    @Test
    void oldRunResetKeepsOnlyTheLatestHoldRequestAlive() throws Exception {
        online = connection();
        hold(first);
        request(first, 1);
        request(first, 2);
        set(first, "startGeneration", first.captureGameGeneration() + 1);
        spectators.onAreaReleased(first);
        drain();
        assertEquals(List.of(2), teleports);
        assertEquals(List.of(false), callbacks);
        request(first, 3);
        online = connection();
        drain();
        assertEquals(List.of(2), teleports);
        request(first, 4);
        online = null;
        games.releaseRoundTransitionHolds(GameTypeEnum.RiptideRush);
        drain();
        assertEquals(List.of(2), teleports);
    }

    @Test
    void repeatedVoidMovesShareOneRescueAndAdmissionInvalidatesIt() throws Exception {
        online = connection();
        hold(first);
        var safe = new Location(world, 3, 65, 0);
        spectators.rescueManaged(online, first, safe);
        spectators.rescueManaged(online, first, safe);
        assertEquals(1, queued.size());
        drain();
        assertEquals(List.of(3), teleports);
        spectators.rescueManaged(online, first, safe);
        games.admission().claimStart(second, List.of(), false, context);
        drain();
        assertEquals(List.of(3), teleports);
    }

    @Test
    void sameArenaAndSameRosterStillRequireANewHold() throws Exception {
        online = connection();
        hold(first);
        request(first, 1);
        var active = registry.claim(first, List.of(), List.of(id), false);
        registry.release(active, ParticipantRegistry.Exit.NEXT_ROUND);
        drain();
        assertTrue(teleports.isEmpty());
        request(first, 2);
        drain();
        assertEquals(List.of(2), teleports);
    }

    @Test
    void ordinaryLocalArenasRetainSpectatorsUntilAdmission() throws Exception {
        var other = allocate(TestArena.class);
        set(other, "gameTypeEnum", GameTypeEnum.TNTRun);
        gameMode(other, GameRunMode.EVENT);
        hold(other);
        spectators.onAreaReleased(other);
        assertSame(other, games.getNextRoundHoldArea(id));
        assertTrue(spectators.isGameSpectator(id));
        assertSame(other, spectators.areaOf(id));
    }

    private void hold(ArenaSlot<?> area) throws Exception {
        var active = registry.claim(area, List.of(), List.of(id), false);
        installSession(area);
        registry.release(active, ParticipantRegistry.Exit.NEXT_ROUND);
        assertTrue(spectators.isGameSpectator(id));
    }

    @SuppressWarnings("unchecked")
    private void installSession(ArenaSlot<?> area) throws Exception {
        var type = Class.forName(SpectatorManager.class.getName() + "$SpectatorSession");
        var constructor =
                type.getDeclaredConstructor(
                        UUID.class,
                        ink.ziip.championshipscore.core.game.slot.ArenaSlot.class,
                        boolean.class);
        constructor.setAccessible(true);
        var sessions =
                (Map<UUID, Object>) field(SpectatorManager.class, "sessions").get(spectators);
        assertNull(sessions.putIfAbsent(id, constructor.newInstance(id, area, false)));
        games.presence().sideline(id, area, SidelineReason.ELIMINATED);
    }

    private Player connection() {
        return proxy(
                Player.class,
                (p, m, args) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "isOnline" -> true;
                            case "teleport" -> {
                                teleports.add(((Location) args[0]).getBlockX());
                                // Stop before Paper's native inventory presentation.
                                yield false;
                            }
                            default -> throw new AssertionError(m.getName());
                        });
    }

    private void request(ArenaSlot<?> area, int x) {
        spectators.teleportManaged(online, area, new Location(world, x, 65, 0), callbacks::add);
    }

    private void drain() {
        assertFalse(queued.isEmpty());
        List.copyOf(queued).forEach(Runnable::run);
        queued.clear();
    }
}

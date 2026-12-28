package ink.ziip.championshipscore.games.frostbite.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.field;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.*;
import java.util.*;

class FrostbiteRecoveryTest {
    @Test
    void interRoundResetClearsRuntimeWithoutUnloadingTheOccupiedWorld() throws Exception {
        try (var f = new Fixture()) {
            InstanceFixture.roster(f.area, new ArrayList<>());
            set(f.area, "pickupArenaOffsets", new HashMap<>());
            set(field(FrostbiteSession.class, "run").get(f.area), "nextRound", true);
            ink.ziip.championshipscore.core.game.instance.InstanceFixture.remaining(
                    f.area.slot(), 45);
            // No map lifecycle is installed: attempting to reload or unload the world fails this
            // fixture. The actual round/runtime cleanup must still run.
            f.area.resetArena();
            assertNull(field(FrostbiteSession.class, "round").get(f.area));
            assertEquals(0, f.area.remainingSeconds());
            assertTrue(f.area.slot().isRoundTransitionPending());
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = GameRunMode.class,
            names = {"GAME", "DAILY", "TEST", "TEST_EVENT"})
    void nonFormalDisconnectKeepsTheSeatAndDoesNotPayAPreStartKill(GameRunMode mode)
            throws Exception {
        for (var stage :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            try (var f = new Fixture()) {
                ink.ziip.championshipscore.support.TestObjects.gameMode(f.area.slot(), mode);
                InstanceFixture.stage(f.area.slot(), stage);
                f.connected = false;
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                assertFalse(f.round.active(f.id), stage.name());
                assertFalse(f.round.freeze(f.other, f.id, 0, 100), stage.name());
                assertFalse(f.round.freeze(f.id, f.other, 0, 100), stage.name());
                assertTrue(f.round.kills().isEmpty());
                assertTrue(f.round.reconnect(f.id));
                assertTrue(f.round.active(f.id));
            }
        }
    }

    @Test
    void formalDisconnectKeepsSeatAndAllowsSameRoundRecoveryInEveryPreparedPhase()
            throws Exception {
        for (var stage :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            try (var f = new Fixture()) {
                ink.ziip.championshipscore.support.TestObjects.gameMode(
                        f.area.slot(), GameRunMode.EVENT);
                InstanceFixture.stage(f.area.slot(), stage);
                f.round.heat(f.id, 60);
                f.connected = false;
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                f.area.handlePlayerQuit(new PlayerQuitEvent(f.player, (String) null));
                assertFalse(f.round.active(f.id));
                assertTrue(f.round.reconnect(f.id), stage.name());
                assertTrue(f.round.active(f.id));
                assertTrue(f.round.heated(f.id, 59));
                assertFalse(f.round.heated(f.id, 60));
            }
        }
    }

    @Test
    void formalRoundContinuesWhenEveryoneIsTemporarilyDisconnected() throws Exception {
        try (var f = new Fixture()) {
            ink.ziip.championshipscore.support.TestObjects.gameMode(
                    f.area.slot(), GameRunMode.EVENT);
            f.connected = false;
            Method tickRound = FrostbiteSession.class.getDeclaredMethod("tickRound");
            tickRound.setAccessible(true);
            tickRound.invoke(f.area);
            assertEquals(GameStageEnum.PROGRESS, f.area.stage());
            assertFalse(f.round.active(f.id));
            assertFalse(f.round.active(f.other));
            assertTrue(f.round.reconnect(f.id));
            assertTrue(f.round.reconnect(f.other));
        }
    }

    @Test
    void sharedSpectatorIdentityBlocksGameplayEvenWithAdventureMode() throws Exception {
        try (var f = new Fixture()) {
            assertTrue(f.area.playing(f.player));
            f.plugin
                    .getGameManager()
                    .presence()
                    .sideline(f.id, f.area.slot(), SidelineReason.RESPAWNING);
            assertFalse(f.area.playing(f.player));
            f.plugin.getGameManager().presence().returnToField(f.id, f.area.slot());
            f.mode = GameMode.SPECTATOR;
            assertFalse(f.area.playing(f.player));
            f.mode = GameMode.ADVENTURE;
            assertTrue(f.area.playing(f.player));
            f.round.leave(f.id);
            assertFalse(f.area.playing(f.player));
        }
    }

    @Test
    void obsoleteJoinCannotTouchOldRoundOrPlayer() throws Exception {
        for (String state :
                List.of("disconnected", "disposed", "ended", "waiting", "unloaded", "new-area")) {
            try (var f = new Fixture()) {
                switch (state) {
                    case "disconnected" -> f.connected = false;
                    case "disposed" -> set(f.area.slot(), "disposed", true);
                    case "ended" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.END);
                    case "waiting" -> InstanceFixture.stage(f.area.slot(), GameStageEnum.WAITING);
                    case "unloaded" -> set(f.plugin, "loaded", false);
                    case "new-area" -> f.owners.clear();
                }
                f.area.handlePlayerJoin(f.player);
                assertTrue(f.round.active(f.id), state);
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object oldServer;
        final UUID id = UUID.randomUUID();
        final UUID other = UUID.randomUUID();
        final List<List<UUID>> teams = List.of(List.of(id), List.of(other));
        final FrostbiteRound round = new FrostbiteRound(teams, 0);
        final FrostbiteSession area = InstanceFixture.isolated(FrostbiteSession.class);
        final TestPlugin plugin = allocate(TestPlugin.class);
        final ParticipantFixture owners;

        final Player player;
        GameMode mode = GameMode.ADVENTURE;
        boolean connected = true;

        Fixture() throws Exception {
            oldServer = field(Bukkit.class, "server").get(null);
            player =
                    (Player)
                            Proxy.newProxyInstance(
                                    Player.class.getClassLoader(),
                                    new Class<?>[] {Player.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getUniqueId" -> id;
                                                case "getGameMode" -> mode;
                                                default ->
                                                        throw new AssertionError(
                                                                "Unexpected player mutation: "
                                                                        + m.getName());
                                            });
            field(Bukkit.class, "server")
                    .set(
                            null,
                            Proxy.newProxyInstance(
                                    Server.class.getClassLoader(),
                                    new Class<?>[] {Server.class},
                                    (p, m, a) ->
                                            switch (m.getName()) {
                                                case "getPlayer" ->
                                                        connected && id.equals(a[0])
                                                                ? player
                                                                : null;
                                                default -> throw new AssertionError(m.getName());
                                            }));
            set(plugin, "loaded", true);
            var manager = allocate(GameManager.class);
            set(plugin, "gameManager", manager);
            owners = new ParticipantFixture(manager);
            var spectators = new SpectatorManager(plugin, manager);

            set(spectators, "loaded", true);
            set(manager, "spectatorManager", spectators);
            InstanceFixture.plugin(area, plugin);
            InstanceFixture.stage(area.slot(), GameStageEnum.PROGRESS);
            ink.ziip.championshipscore.support.TestObjects.gameMode(area.slot(), GameRunMode.GAME);
            InstanceFixture.roster(area, List.of(id, other));
            set(area, "round", round);
            owners.claim(area.slot(), id);
            for (String name :
                    List.of(
                            "freezeLocations",
                            "invisibleUntil",
                            "collisionBefore",
                            "meleeCooldown",
                            "useCooldown",
                            "fullPickupHintAt",
                            "avalancheClouds")) set(area, name, new HashMap<>());
            set(area, "props", new ArrayList<>());
            set(area, "shots", new HashMap<>());
            set(area, "zones", new ArrayList<>());
            set(area, "pickups", new ArrayList<>());
            set(area, "supplyHints", new GamePickup.Hints());
        }

        @Override
        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }

    @Test
    void unexpectedDeathKeepsSeatAndSchedulesAutoRespawn() throws Exception {
        for (var phase :
                List.of(
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS)) {
            try (var f = new Fixture()) {
                InstanceFixture.stage(f.area.slot(), phase);
                f.connected = false;
                var scheduler =
                        org.mockito.Mockito.mock(org.bukkit.scheduler.BukkitScheduler.class);
                set(f.area.slot(), "scheduler", scheduler);
                var event =
                        org.mockito.Mockito.mock(org.bukkit.event.entity.PlayerDeathEvent.class);
                org.mockito.Mockito.when(event.getEntity()).thenReturn(f.player);
                f.area.handlePlayerDeath(event);
                org.mockito.Mockito.verify(scheduler)
                        .runTaskLater(
                                org.mockito.Mockito.eq(f.plugin),
                                org.mockito.Mockito.any(Runnable.class),
                                org.mockito.Mockito.eq(1L));
                assertTrue(f.round.reconnect(f.id));
                assertTrue(f.round.kills().isEmpty());
            }
        }
    }
}

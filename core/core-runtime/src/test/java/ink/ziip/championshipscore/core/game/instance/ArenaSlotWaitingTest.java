package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.SpectatorManager;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.util.*;

class ArenaSlotWaitingTest {
    @Test
    void settlementKeepsEliminatedPlayersManagedAndFloatsSurvivors() throws Exception {
        try (var f = new Fixture()) {
            f.managed = true;
            f.lastMode = GameMode.SPECTATOR;
            f.area.recovery().stabilizeForSettlement();
            assertEquals(0, f.modeChanges);
            assertTrue(f.managed);
            verify(f.spectators).refreshPresentation(f.player);
            f.managed = false;
            f.area.recovery().stabilizeForSettlement();
            assertEquals(GameMode.ADVENTURE, f.lastMode);
            assertTrue(f.flying && f.allowFlight);
            assertEquals(0, f.teleports);
            verify(f.inventory, times(2)).clear();
            f.state.verify(() -> PlayerStateService.resetVitals(f.player), times(2));
        }
    }

    @Test
    void localHoldStaysPutUntilTheNextBoutEvenWithoutModeEvents() throws Exception {
        try (var f = new Fixture()) {
            set(f.area, "gameTypeEnum", GameTypeEnum.TNTRun);
            f.area.completePostGame(true);
            assertTrue(f.managed);
            assertEquals(GameMode.SPECTATOR, f.lastMode);
            assertEquals(0, f.teleports);
            verify(f.spectators).prepareParticipantTransition(f.player, f.area);
            var session = InstanceFixture.isolated(Opening.class, f.area);
            InstanceFixture.roster(session, List.of(f.id));
            InstanceFixture.stage(f.area, GameStageEnum.LOADING);
            ((SlotLifecycle<?>) f.area).prepareAfterPreload();
            verify(f.spectators).resumeParticipant(f.player, f.area);
            assertFalse(f.managed || f.flying || f.allowFlight);
            assertTrue(session.eligible);
            assertEquals(1, f.teleports);
        }
    }

    private static final class Opening
            extends ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession<
                    ink.ziip.championshipscore.core.game.config.BaseGameConfig> {
        boolean eligible;

        Opening() {
            super(null);
        }

        @Override
        public void prepareBout(int index) {
            assertEquals(0, index);
            var player = Bukkit.getPlayer(participants().iterator().next());
            eligible = slot.isGameplayParticipant(player);
            if (eligible) player.teleport(slot.getSpectatorSpawnLocation());
        }
    }

    @Test
    void everyGameKeepsParticipantsInArenaUntilItsFinalSettlement() throws Exception {
        for (GameTypeEnum game : GameTypeEnum.values()) {
            for (boolean nextRound : new boolean[] {true, false}) {
                try (var f = new Fixture()) {
                    set(f.area, "gameTypeEnum", game);
                    f.area.completePostGame(nextRound);
                    assertEquals(!nextRound, f.area.lobbyTeleport, game.name());
                    assertEquals(nextRound, f.manager.held, game.name());
                    assertEquals(nextRound ? 0 : 1, f.area.spectatorReleases, game.name());
                    assertSame(f.arena, f.playerWorld);
                    assertEquals(1, f.area.resets);
                    assertEquals(GameStageEnum.WAITING, f.area.getGameStageEnum());
                    f.area.completePostGame(nextRound);
                    assertEquals(1, f.area.resets, "Settlement must be idempotent");
                }
            }
        }
    }

    @Test
    void resultReconnectKeepsArenaPositionAndRestoresWrongWorldToArena() throws Exception {
        try (var f = new Fixture()) {
            assertTrue(f.area.recovery().rejoin(f.player));
            assertFalse(f.area.lobbyTeleport);
            assertEquals(0, f.teleports);
            f.playerWorld = world("lobby");
            assertTrue(f.area.recovery().rejoin(f.player));
            assertSame(f.arena, f.playerWorld);
            assertEquals(1, f.teleports);
            assertFalse(f.area.lobbyTeleport);
        }
    }

    @Test
    void staleRecoveryCannotMoveAReplacementConnectionOrAnotherRun() throws Exception {
        for (String stale :
                List.of("connection", "owner", "stage", "released", "disposed", "unloaded")) {
            try (var f = new Fixture()) {
                switch (stale) {
                    case "connection" -> f.connected = false;
                    case "owner" -> f.manager.owner = null;
                    case "stage" -> set(f.area, "gameStageEnum", GameStageEnum.PROGRESS);
                    case "released" -> f.area.completePostGame(true);
                    case "disposed" -> set(f.area, "disposed", true);
                    case "unloaded" -> set(f.plugin, "loaded", false);
                }
                int sanitized = f.area.sanitizations, moved = f.teleports;
                assertFalse(f.area.recovery().rejoin(f.player), stale);
                assertEquals(sanitized, f.area.sanitizations, stale);
                assertEquals(moved, f.teleports, stale);
            }
        }
    }

    @Test
    void loadingRestoresOnlyTheCurrentConnectionAndDoesNotTeleportToLobby() throws Exception {
        try (var f = new Fixture()) {
            set(f.area, "gameStageEnum", GameStageEnum.LOADING);
            assertTrue(f.area.recovery().rejoin(f.player));
            assertEquals(0, f.modeChanges);
            assertEquals(0, f.teleports);
            f.connected = false;
            assertFalse(f.area.recovery().rejoin(f.player));
            f.connected = true;
            f.manager.owner = null;
            assertFalse(f.area.recovery().rejoin(f.player));
            assertEquals(0, f.modeChanges);
            assertEquals(0, f.teleports);
        }
    }

    @Test
    void introductionCannotApplyModeWhenTeleportIsCancelledOrRedirected() throws Exception {
        for (boolean cancelled : List.of(false, true)) {
            try (var f = new Fixture()) {
                set(f.area, "gameStageEnum", GameStageEnum.PREPARATION);
                f.area.introducing = true;
                f.teleportAllowed = !cancelled;
                f.onTeleport =
                        () -> {
                            if (!cancelled) f.playerWorld = world("wrong");
                        };
                assertTrue(f.area.recovery().rejoin(f.player));
                assertEquals(0, f.modeChanges);
            }
        }
    }

    @Test
    void rejoinLeavesLobbyBeforeSettingIntroductionModeAndRechecksConnection() throws Exception {
        for (boolean disconnect : List.of(false, true)) {
            try (var f = new Fixture()) {
                set(f.area, "gameStageEnum", GameStageEnum.PREPARATION);
                f.area.introducing = true;
                f.playerWorld = world("lobby");
                f.onTeleport =
                        () -> {
                            assertEquals(0, f.modeChanges);
                            f.lastMode = GameMode.SURVIVAL;
                            if (disconnect) f.connected = false;
                        };
                assertTrue(f.area.recovery().rejoin(f.player));
                assertSame(f.arena, f.playerWorld);
                assertEquals(1, f.teleports);
                assertEquals(disconnect ? GameMode.SURVIVAL : GameMode.ADVENTURE, f.lastMode);
                assertEquals(disconnect ? 0 : 1, f.modeChanges);
            }
        }
    }

    @Test
    void introductionAppliesTheArenaModeOnlyToOnlineParticipants() throws Exception {
        try (var f = new Fixture()) {
            f.area.recovery().introduce();
            assertEquals(org.bukkit.GameMode.ADVENTURE, f.lastMode);
            assertEquals(1, f.modeChanges);
            f.connected = false;
            f.area.recovery().introduce();
            assertEquals(1, f.modeChanges);
            assertEquals(0, f.teleports);
        }
    }

    @Test
    void roundHoldReconnectReturnsToArenaWithoutLobbyRouting() throws Exception {
        try (var f = new Fixture()) {
            f.playerWorld = world("lobby");
            f.area.prepareParticipantForNextRound(f.player);
            assertSame(f.arena, f.playerWorld);
            assertEquals(1, f.teleports);
            assertFalse(f.area.lobbyTeleport);
        }
    }

    private static World world(String name) {
        return proxy(
                World.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getName" -> name;
                            case "getMinHeight" -> -64;
                            case "getUID" ->
                                    UUID.nameUUIDFromBytes(
                                            name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                            case "equals" -> p == a[0];
                            case "hashCode" -> System.identityHashCode(p);
                            default -> null;
                        });
    }

    private static final class Fixture implements AutoCloseable {
        final Object previousServer = field(Bukkit.class, "server").get(null);
        final UUID id = UUID.randomUUID();
        final World arena = world("arena");
        final TestPlugin plugin = allocate(TestPlugin.class);
        final Area area = allocate(Area.class);
        final Manager manager = allocate(Manager.class);
        final PlayerInventory inventory = mock(PlayerInventory.class);
        final SpectatorManager spectators = mock(SpectatorManager.class, RETURNS_DEEP_STUBS);
        final org.mockito.MockedStatic<PlayerStateService> state =
                mockStatic(PlayerStateService.class);
        boolean managed, flying, allowFlight;
        World playerWorld = arena;
        boolean teleportAllowed = true;
        int teleports, modeChanges;
        Runnable onTeleport = () -> {};
        boolean connected = true;
        org.bukkit.GameMode lastMode;
        final Player player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "isOnline" -> connected;
                                    case "getY" -> 75D;
                                    case "getInventory" -> inventory;
                                    case "getGameMode" -> lastMode;
                                    case "setFlying" -> {
                                        flying = (boolean) a[0];
                                        yield null;
                                    }
                                    case "setAllowFlight" -> {
                                        allowFlight = (boolean) a[0];
                                        yield null;
                                    }
                                    case "setGameMode" -> {
                                        modeChanges++;
                                        lastMode = (org.bukkit.GameMode) a[0];
                                        yield null;
                                    }
                                    case "getWorld" -> playerWorld;
                                    case "teleport" -> {
                                        playerWorld = ((Location) a[0]).getWorld();
                                        teleports++;
                                        onTeleport.run();
                                        yield teleportAllowed;
                                    }
                                    default -> null;
                                });

        Fixture() throws Exception {
            field(Bukkit.class, "server")
                    .set(
                            null,
                            proxy(
                                    Server.class,
                                    (p, m, a) ->
                                            m.getName().equals("getPlayer") && connected
                                                    ? player
                                                    : null));
            set(plugin, "loaded", true);
            set(plugin, "isEnabled", true);
            set(manager, "spectatorManager", spectators);
            state.when(() -> PlayerStateService.revive(player, null)).thenReturn(true);
            state.when(() -> PlayerStateService.disableFlight(player)).thenCallRealMethod();
            when(spectators.isGameSpectator(id)).thenAnswer(ignored -> managed);
            doReturn(area).when(spectators).areaOf(id);
            when(spectators.isExcludedFromGameplay(id))
                    .thenAnswer(ignored -> managed || lastMode == GameMode.SPECTATOR);
            doAnswer(
                            ignored -> {
                                managed = true;
                                lastMode = GameMode.SPECTATOR;
                                flying = allowFlight = true;
                                return null;
                            })
                    .when(spectators)
                    .prepareParticipantTransition(player, area);
            doAnswer(
                            ignored -> {
                                managed = false;
                                return null;
                            })
                    .when(spectators)
                    .resumeParticipant(player, area);
            set(plugin, "gameManager", manager);
            var daily = new DailyManager(plugin, null);
            set(plugin, "dailyManager", daily);
            set(area, "plugin", plugin);
            set(
                    area,
                    "recovery",
                    new ParticipantRecovery(area) {
                        @Override
                        void clear(Player player, boolean teleport) {
                            area.sanitizations++;
                            area.lobbyTeleport |= teleport;
                        }
                    });
            set(area, "gameStageEnum", GameStageEnum.END);
            ink.ziip.championshipscore.core.game.instance.InstanceFixture.enableReset(area);
            area.openResults();

            area.ids = List.of(id);
            area.destination = new Location(arena, 4, 80, 6);
            manager.owner = area;
        }

        public void close() throws Exception {
            state.close();
            field(Bukkit.class, "server").set(null, previousServer);
        }
    }

    private static final class Area extends TestArena {
        List<UUID> ids;
        Location destination;
        boolean lobbyTeleport, introducing;

        @Override
        public boolean isIntroductionPhase() {
            return introducing;
        }

        @Override
        protected Location resolveParticipantIntroductionSpawn(Player player) {
            return destination;
        }

        int resets, spectatorReleases, sanitizations;

        @Override
        protected org.bukkit.GameMode participantIntroductionMode() {
            return org.bukkit.GameMode.ADVENTURE;
        }

        void openResults() {
            beginPostGameSettlement();
        }

        private Area() {
            super(null, null);
        }

        public Collection<UUID> getParticipantUniqueIds() {
            return ids;
        }

        public Location getSpectatorSpawnLocation() {
            return destination;
        }

        @Override
        public void teleportSpectatorAsync(Player player, Location location) {
            player.teleport(location);
        }

        public void releaseAllSpectators() {
            spectatorReleases++;
        }

        protected void logGame(java.util.logging.Level level, String event, String message) {}

        @Override
        public void resetArea() {
            resets++;
        }
    }

    private static final class Manager extends GameManager {
        Area owner;
        boolean held;

        private Manager() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        public ArenaSlot<?> getBasePlayerArea(UUID id) {
            return owner;
        }

        @Override
        public void releaseInstanceParticipants(
                ink.ziip.championshipscore.core.game.slot.ArenaSlot<?> area) {
            if (area.isRoundTransitionPending()) {
                held = true;
                for (UUID id : area.getParticipantUniqueIds())
                    area.prepareParticipantForNextRound(Bukkit.getPlayer(id));
            }
        }
    }
}

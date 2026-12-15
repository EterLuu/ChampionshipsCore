package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class ArenaSlotWaitingTest {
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
            assertEquals(1, f.modeChanges);
            assertEquals(0, f.teleports);
            f.connected = false;
            assertFalse(f.area.recovery().rejoin(f.player));
            f.connected = true;
            f.manager.owner = null;
            assertFalse(f.area.recovery().rejoin(f.player));
            assertEquals(1, f.modeChanges);
            assertEquals(0, f.teleports);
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
        World playerWorld = arena;
        int teleports, modeChanges;
        boolean connected = true;
        org.bukkit.GameMode lastMode;
        final Player player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "isOnline" -> connected;
                                    case "setGameMode" -> {
                                        modeChanges++;
                                        lastMode = (org.bukkit.GameMode) a[0];
                                        yield null;
                                    }
                                    case "getWorld" -> playerWorld;
                                    case "teleport" -> {
                                        playerWorld = ((Location) a[0]).getWorld();
                                        teleports++;
                                        yield true;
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
            var blocks = allocate(CountdownBlockDisappearance.class);
            set(blocks, "snapshots", new ArrayList<>());
            set(area, "countdownBlockDisappearance", blocks);
            area.ids = List.of(id);
            area.destination = new Location(arena, 4, 80, 6);
            manager.owner = area;
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, previousServer);
        }
    }

    private static final class Area extends TestArena {
        List<UUID> ids;
        Location destination;
        boolean lobbyTeleport;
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

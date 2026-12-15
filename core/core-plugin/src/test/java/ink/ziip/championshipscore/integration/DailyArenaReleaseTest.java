package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.daily.DailyManager;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.DailySessionFixture;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourWarriorSession;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.*;

import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.logging.Logger;

class DailyArenaReleaseTest {
    private Object previous;
    private Area area;
    private DailyManager daily;
    private Games games;
    private Teams teams;
    private final UUID player = UUID.randomUUID();

    @BeforeEach
    void registerSession() throws Exception {
        var server = field(Bukkit.class, "server");
        previous = server.get(null);
        server.set(
                null,
                proxy(
                        Server.class,
                        (self, method, args) ->
                                switch (method.getName()) {
                                    case "isPrimaryThread" -> true;
                                    case "getOnlinePlayers" -> List.of();
                                    default -> null;
                                }));
        var core = allocate(ChampionshipsCore.class);
        games = allocate(Games.class);
        teams = allocate(Teams.class);
        daily = new DailyManager(core, null);
        set(core, "logger", Logger.getAnonymousLogger());
        set(core, "gameManager", games);
        set(core, "teamManager", teams);
        set(core, "dailyManager", daily);
        set(core, "visibilityManager", new PlayerVisibilityManager(core));
        area = allocate(Area.class);
        set(area, "plugin", core);
        set(area, "gameTypeEnum", GameTypeEnum.ParkourWarrior);
        set(area, "gameStageEnum", GameStageEnum.WAITING);
        InstanceFixture.enablePairedReset(area);
        area.prepareRunMode(GameRunMode.DAILY);
        area.start();
        var roster = Set.of(player);
        var team = new ChampionshipTeam(-1, "daily", "BLUE", "#112233", roster, null) {};
        var session =
                new DailySession(
                        UUID.randomUUID(),
                        GameTypeEnum.ParkourWarrior,
                        "map",
                        area,
                        List.of(team),
                        roster,
                        1L);
        assertTrue(DailySessionFixture.register(daily, session));
    }

    @AfterEach
    void restoreServer() throws Exception {
        field(Bukkit.class, "server").set(null, previous);
    }

    @Test
    void resetFailureCannotHoldTheTeamAndOnlyTheEmptySlotIsRetried() {
        var run = area.currentRun();
        area.results();
        area.fail = true;
        var error = assertThrows(IllegalStateException.class, () -> area.completePostGame(false));
        assertReleased();
        assertSame(
                error,
                assertThrows(CompletionException.class, () -> run.restoration().join()).getCause());
        assertEquals(GameStageEnum.END, area.getGameStageEnum());
        area.fail = false;
        assertTrue(run.stopAndRestore(true).join());
        assertReleased();
        assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
        assertEquals(2, area.resets);
    }

    @Test
    void abortFromEndWithoutAnOpenDisplayReleasesTheOriginalAdmission() {
        var run = area.currentRun();
        area.endWithoutResult();
        assertTrue(area.abortAndReset().join());
        assertReleased();
        assertNotSame(run, area.currentRun());
        assertTrue(run.restoration().join());
        assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
        assertEquals(1, area.resets);
    }

    @Test
    void brokenGameEndStillReleasesPlayersBeforeReturningTheFailure() {
        var run = area.currentRun();
        area.endFailure = new IllegalArgumentException("end callback failed");
        assertSame(
                area.endFailure, assertThrows(IllegalArgumentException.class, area::abortAndReset));
        assertReleased();
        assertEquals(GameStageEnum.WAITING, area.getGameStageEnum());
        assertTrue(run.restoration().join());
        assertEquals(1, area.resets);
    }

    private void assertReleased() {
        assertEquals(1, games.releases);
        assertNull(daily.session(player));
        assertNull(daily.session(area));
        assertEquals(1, teams.removed);
    }

    private static final class Teams extends TeamManager {
        int removed;

        Teams() {
            super(null);
        }

        @Override
        public void removeTransientTeams(Collection<ChampionshipTeam> teams) {
            removed += teams.size();
        }
    }

    private static final class Games extends GameManager {
        int releases;

        Games() {
            super(null, GameModule::createAll);
        }

        @Override
        public void releaseInstanceParticipants(ArenaSlot<?> area) {
            releases++;
        }
    }

    private static final class Area extends ArenaSlot<ParkourWarriorConfig> {
        RuntimeException endFailure;
        boolean fail;
        int resets;

        Area() {
            super(null, GameTypeEnum.ParkourWarrior, null, ParkourWarriorSession::new);
        }

        void start() {
            transitionTo(GameStageEnum.LOADING);
        }

        void results() {
            beginPostGameSettlement();
        }

        void endWithoutResult() {
            transitionTo(GameStageEnum.END);
        }

        @Override
        public void endGame() {
            if (endFailure != null) throw endFailure;
            super.endGame();
        }

        @Override
        public void resetArea() {
            resets++;
            if (fail) throw new IllegalStateException("reset failed");
        }

        @Override
        public void releaseAllSpectators() {}

        @Override
        protected void logGame(java.util.logging.Level level, String event, String message) {}
    }
}

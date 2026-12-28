package ink.ziip.championshipscore.core.schedule;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.core.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.*;

class PairedScheduleTest {
    private static List<List<TwoVTwoVector>> roundPairs(List<ChampionshipTeam> teams) {
        return FormalPairingScheduler.roundRobin(
                teams, FormalPairingScheduler.totalRounds(teams.size()));
    }

    @Test
    void fullSuiteRequiresAuthenticatedSeatsAndCoversAllPairs() {
        var plugin = mock(RuntimePlugin.class);
        var tests = mock(TestSessionManager.class);
        when(plugin.getTestSessionManager()).thenReturn(tests);
        List<ChampionshipTeam> teams = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            var team = mock(ChampionshipTeam.class);
            when(team.getName()).thenReturn("team-" + i);
            var members = new ArrayList<TeamMemberEntry>();
            for (int j = 0; j < 4; j++) {
                int index = i * 4 + j;
                members.add(new TeamMemberEntry(index, UUID.randomUUID(), "seat" + index, i));
            }
            when(team.getTeamMemberEntries()).thenReturn(members);
            teams.add(team);
        }
        when(tests.telemetryExpiryMillis(anyString(), any())).thenReturn(Long.MAX_VALUE);
        assertFalse(FormalEventMapResolver.fullSuiteRoster(plugin, teams, false));
        assertFalse(FormalEventMapResolver.fullSuiteRoster(plugin, teams.subList(0, 8), true));
        assertTrue(FormalEventMapResolver.fullSuiteRoster(plugin, teams, true));
        when(tests.telemetryExpiryMillis(eq("seat63"), any())).thenReturn(0L);
        assertFalse(FormalEventMapResolver.fullSuiteRoster(plugin, teams, true));
        assertEquals(9, FormalPairingScheduler.totalRounds(16));
        assertEquals(5, FormalPairingScheduler.openingDraw(teams, 9).size());
        var draws = FormalPairingScheduler.openingDraw(teams, 15);
        assertEquals(15, draws.size());
        var opponents = new HashSet<String>();
        for (var pairs : draws) {
            assertEquals(8, pairs.size());
            FormalPairingScheduler.rememberOpponents(pairs, opponents);
        }
        assertEquals(120, opponents.size());
    }

    @Test
    void roundRobinPairsEveryTeamOncePerRoundWithoutRepeatingOpponents() {
        for (int count = 2; count <= 16; count += 2) {
            List<ChampionshipTeam> teams = new ArrayList<>();
            for (int id = 0; id < count; id++) teams.add(new TestTeam(id));
            var rounds = roundPairs(teams);
            assertEquals(Math.min(9, count - 1), rounds.size());
            Set<Set<ChampionshipTeam>> matches = new HashSet<>();
            for (var round : rounds) {
                Set<ChampionshipTeam> playing = new HashSet<>();
                assertEquals(count / 2, round.size());
                for (var pair : round) {
                    assertTrue(playing.add(pair.getTeamOne()));
                    assertTrue(playing.add(pair.getTeamTwo()));
                    assertTrue(matches.add(Set.of(pair.getTeamOne(), pair.getTeamTwo())));
                }
                assertEquals(Set.copyOf(teams), playing);
            }
        }
    }

    @Test
    void invalidTeamCountsAndRepeatedTeamsCannotCreateASchedule() {
        var team = new TestTeam(1);
        assertTrue(roundPairs(List.of()).isEmpty());
        assertTrue(roundPairs(List.of(team)).isEmpty());
        assertTrue(roundPairs(List.of(team, team)).isEmpty());
        assertEquals(3, roundPairs(List.of(team, new TestTeam(2), new TestTeam(3))).size());
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            super(id, "team-" + id, "red", "#FFFFFF", null);
        }
    }

    @Test
    void previousParticipantCanWatchThenReturnWithoutSpectatorFlags() {
        var presence = new ActorPresenceRegistry();
        var first = mock(ArenaSlot.class);
        var second = mock(ArenaSlot.class);
        for (var slot : List.of(first, second)) {
            when(slot.isEventRun()).thenReturn(true);
            when(slot.getRunMode()).thenReturn(GameRunMode.EVENT);
            when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.ParkourTag);
        }
        var id = UUID.randomUUID();
        var roster = List.of(id);
        presence.claim(first, roster, true);
        assertFalse(presence.watchBye(id, second));
        presence.sideline(id, first, SidelineReason.ELIMINATED);
        presence.release(first, roster, true, Map.of());
        assertTrue(presence.watchBye(id, second));
        assertTrue(presence.isExcludedFromGameplay(id));
        assertTrue(presence.presenceOf(id).held());
        assertTrue(presence.watch(id, second));
        var watching = presence.presenceOf(id);
        assertTrue(watching.external());
        assertTrue(presence.holdViewer(id, watching));
        assertFalse(presence.leaveViewer(id, watching));
        assertTrue(presence.leaveViewer(id, presence.presenceOf(id)));
        presence.claim(first, roster, false);
        assertTrue(presence.isAliveCompetitor(id));
        assertFalse(presence.isSpectating(id));
        assertTrue(presence.viewers().isEmpty());
    }

    @Test
    void scheduleRoutesOnlyTheOmittedTeamAndAllCourtsPlayToCompletion() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var owner = mock(ScheduleManager.class);
        var game = GameTypeEnum.ParkourTag;
        for (int n : List.of(3, 5, 7, 9)) {
            var schedule = new PairedSchedule(plugin, owner, game);
            List<ChampionshipTeam> teams = new ArrayList<>();
            for (int i = 0; i < n; i++)
                teams.add(
                        new ChampionshipTeam(
                                i,
                                "team" + i,
                                "red",
                                "#ffffff",
                                Set.of(UUID.randomUUID()),
                                null) {});
            var plan =
                    new EventStartSelection(
                            game,
                            Collections.nCopies(
                                    n,
                                    new RoundMap(
                                            "test",
                                            ArenaSelection.explicit(
                                                    java.util.stream.IntStream.range(0, n / 2)
                                                            .boxed()
                                                            .toList()),
                                            ArenaSelection.all())),
                            new EventRoster(teams));
            set(schedule, "selection", plan);
            set(schedule, "enabled", true);
            assertTrue(schedule.prepareSchedule(plan));
            var court = mock(ArenaSlot.class);
            var admission = plugin.getGameManager().admission();
            var routes = plugin.getGameManager().getSpectatorManager().routes();
            Set<UUID> seen = new HashSet<>();
            Set<String> played = new HashSet<>();
            doAnswer(
                            call -> {
                                List<TwoVTwoVector> pairs = call.getArgument(2);
                                assertEquals(n / 2, pairs.size());
                                for (var pair : pairs)
                                    assertTrue(
                                            played.add(
                                                    FormalPairingScheduler.opponentKey(
                                                            pair.getTeamOne(), pair.getTeamTwo())));
                                return List.of(court);
                            })
                    .when(admission)
                    .startPaired(eq(game), eq("test"), anyList(), any(), anyBoolean(), any());
            doAnswer(
                            call -> {
                                Collection<UUID> ids = call.getArgument(1);
                                assertTrue(seen.addAll(ids));
                                return null;
                            })
                    .when(routes)
                    .watchBye(same(court), anyCollection());
            for (int r = 1; r <= n; r++) {
                schedule.subRound = r;
                assertTrue(schedule.openRound().toCompletableFuture().join());
                assertEquals(r < n, schedule.planNextRound());
            }
            assertEquals(n, seen.size());
            assertEquals(n * (n - 1) / 2, played.size());
            schedule.endSchedule();
            assertFalse(schedule.isEnabled());
        }
    }

    @Test
    void explicitSmallMapPlaysEveryPairInSeparateBatches() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var game = GameTypeEnum.BattleBox;
        var schedule = new PairedSchedule(plugin, mock(ScheduleManager.class), game);
        var teams = new ArrayList<ChampionshipTeam>();
        for (int i = 0; i < 4; i++)
            teams.add(
                    new ChampionshipTeam(
                            i, "team" + i, "red", "#ffffff", Set.of(UUID.randomUUID()), null) {});
        var plan =
                new EventStartSelection(
                        game,
                        Collections.nCopies(6, RoundMap.single("small")),
                        new EventRoster(teams));
        set(schedule, "selection", plan);
        set(schedule, "enabled", true);
        assertTrue(schedule.prepareSchedule(plan));
        Set<String> seen = new HashSet<>();
        var controller = plugin.getGameManager().admission();
        doAnswer(
                        call -> {
                            List<TwoVTwoVector> pairs = call.getArgument(2);
                            assertEquals(1, pairs.size());
                            var pair = pairs.getFirst();
                            assertTrue(
                                    seen.add(
                                            FormalPairingScheduler.opponentKey(
                                                    pair.getTeamOne(), pair.getTeamTwo())));
                            return List.of();
                        })
                .when(controller)
                .startPaired(eq(game), eq("small"), anyList(), any(), anyBoolean(), any());
        for (int i = 1; i <= 6; i++) {
            schedule.subRound = i;
            assertTrue(schedule.openRound().toCompletableFuture().join());
            assertEquals(i < 6, schedule.planNextRound());
        }
        assertEquals(6, seen.size());
    }
}

package ink.ziip.championshipscore.core.test;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.game.instance.RunResult;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.GameStartService;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.rank.PointSubmission;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.test.auth.TestAuthGateway;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestLeaseFixture;
import ink.ziip.championshipscore.support.TestMapConfig;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class TestSessionLifecycleTest {
    @org.junit.jupiter.api.BeforeEach
    void enableGameTestsForFixture() {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = true;
    }

    @Test
    void rosterOwnershipSpansPreparationAndRestoreButReleasesDevelopersWhoLeave() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            UUID bot = f.ids.getFirst();
            UUID unrelated = UUID.randomUUID();
            assertTrue(f.manager.ownsRosterMember(bot));
            assertFalse(f.manager.ownsRosterMember(unrelated));
            var developer = f.player(unrelated, "developer");
            f.manager.joinDeveloper(1, developer);
            assertTrue(f.manager.ownsRosterMember(unrelated));
            assertFalse(f.manager.ownsRosterMember(bot));
            f.manager.leaveDeveloper(1, developer);
            assertFalse(f.manager.ownsRosterMember(unrelated));
            f.authenticate(0);
            f.flush();
            var area = f.area();
            f.start(area);
            var closing = f.manager.closeActiveSessionAsync();
            UUID remaining = f.ids.get(1);
            assertTrue(f.manager.ownsRosterMember(remaining));
            area.restore.complete(false);
            assertTrue(closing.toCompletableFuture().isCompletedExceptionally());
            assertTrue(f.manager.ownsRosterMember(remaining));
            area.restore = new CompletableFuture<>();
            f.manager.closeActiveSessionAsync();
            area.restore.complete(true);
            assertEquals(TestSessionState.CLOSED, session.state());
            assertFalse(f.manager.ownsRosterMember(remaining));
        }
    }

    @Test
    void unloadRetainsTestOwnershipUntilAsynchronousRestoreCompletes() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            f.start(area);

            f.manager.unload();

            assertTrue(f.manager.isCleaningUp());
            assertEquals(TestSessionState.STOPPING, session.state());
            assertTrue(f.manager.ownsRosterMember(f.ids.getFirst()));

            area.restore.complete(true);
            f.flush();

            assertFalse(f.manager.isCleaningUp());
            assertEquals(TestSessionState.CLOSED, session.state());
            assertFalse(f.manager.ownsRosterMember(f.ids.getFirst()));
        }
    }

    @Test
    void developerCannotReplaceBotWhileQueuedForDaily() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var developer = f.player(UUID.randomUUID(), "queuedDev");
            var daily = allocate(ink.ziip.championshipscore.core.daily.DailyManager.class);
            f.games
                    .presence()
                    .queue(
                            java.util.Set.of(developer.getUniqueId()),
                            ink.ziip.championshipscore.spi.game.GameTypeEnum.TNTRun);
            set(f.plugin, "dailyManager", daily);
            assertThrows(IllegalStateException.class, () -> f.manager.joinDeveloper(1, developer));
            assertEquals(TestSessionState.READY, session.state());
            assertFalse(f.manager.ownsRosterMember(developer.getUniqueId()));
            assertTrue(f.manager.ownsRosterMember(f.ids.getFirst()));
            assertEquals(16, f.teams.live.size());
        }
    }

    @Test
    void nextRoundReadmissionTimeoutFailsClosedAndOldRetryCannotTouchNewSession() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            session.start();
            var orchestrator =
                    new TestEventOrchestrator(
                            f.manager,
                            new TestEventPlan(
                                    "next", List.of(new TestEventPlan.Round("tntrun", "trial"))));
            set(f.manager, "eventOrchestrator", orchestrator);
            var attempt =
                    TestSessionManager.class.getDeclaredMethod(
                            "awaitNextRoundPlayers",
                            TestEventOrchestrator.class,
                            int.class,
                            long.class);
            attempt.setAccessible(true);
            attempt.invoke(f.manager, orchestrator, 0, System.nanoTime() - 1);
            assertEquals(TestSessionState.FAILED, session.state());
            assertTrue(f.teams.live.isEmpty());
            var next = f.manager.createSession(TestSessionMode.SINGLE_GAME, roster());
            attempt.invoke(f.manager, orchestrator, 0, System.nanoTime() - 1);
            assertSame(next, f.manager.activeSession());
            assertEquals(TestSessionState.AUTHENTICATING, next.state());
        }
    }

    @Test
    void nextRoundNeedsAllConnectionsAndFreshAuthAfterPrelogin() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            session.start();
            assertFalse(f.manager.isRosterReadyForRound());
            for (int i = 0; i < 64; i++) f.player(f.ids.get(i), "testbot" + i);
            assertTrue(f.manager.isRosterReadyForRound());
            UUID id = f.ids.getFirst();
            var now = Instant.now();
            assertTrue(f.manager.hasUsableReconnectLease("testbot0", id));
            var attempt = f.manager.observePreLogin("testbot0", id, now);
            assertFalse(f.manager.isRosterReadyForRound());
            f.manager.confirmAuthMeLogin(attempt.binding(), "testbot0", now);
            assertTrue(f.manager.isRosterReadyForRound());
            session.complete();
            assertFalse(f.manager.hasUsableReconnectLease("testbot0", id));
        }
    }

    @Test
    void quitBetweenNewPreloginAndJoinCannotReleaseTheNewObservation() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var id = f.ids.getFirst();
            var old = f.player(id, "testbot0");
            var now = Instant.now();
            var next = f.manager.observePreLogin("testbot0", id, now).binding();
            f.manager.onPlayerDisconnect(old, null);
            assertTrue(f.manager.ownsLogin(next, now));
            assertTrue(session.roster().isComplete());
            assertFalse(f.manager.isAuthenticatedTestIdentity("testbot0", id));
            f.manager.confirmAuthMeLogin(next, "testbot0", now);
            assertTrue(f.manager.isAuthenticatedTestIdentity("testbot0", id));
        }
    }

    @Test
    void frozenRosterKeepsSeatButNeverTheOldLoginWhenLeavingCore() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            session.start();
            UUID id = f.ids.getFirst();
            var bot = f.player(id, "testbot0");
            assertTrue(f.manager.canTransferParticipant(id));
            f.manager.onPlayerDisconnect(bot, null);
            assertFalse(f.manager.canTransferParticipant(id));
            assertTrue(session.roster().isComplete());
            assertTrue(f.manager.hasUsableReconnectLease("testbot0", id));
            assertFalse(f.manager.isAuthenticatedTestIdentity("testbot0", id));
        }
    }

    @Test
    void failedIdentityCacheAdmissionNeverMarksTheLastSeatReady() throws Exception {
        try (var f = new Fixture()) {
            f.manager.createSession(TestSessionMode.SINGLE_GAME, roster());
            for (int i = 0; i < 63; i++) f.authenticate(i);
            var id = UUID.randomUUID();
            var now = Instant.now();
            TestLeaseFixture.grant(f.manager, "testbot63", id, now.plusSeconds(3600), now);
            var observation = f.manager.observePreLogin("testbot63", id, now).binding();
            f.players.addPlayer(id);
            assertThrows(
                    IllegalStateException.class,
                    () -> f.manager.confirmAuthMeLogin(observation, "testbot63", now));
            f.flush();
            assertFalse(f.manager.isReady());
            assertFalse(f.manager.isAuthenticatedTestIdentity("testbot63", id));
            assertTrue(f.teams.live.isEmpty());
            assertTrue(f.cached(id));
        }
    }

    @Test
    void authenticatedSnapshotCannotStartWhileItsConnectionsAreOffline() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var error = assertThrows(IllegalStateException.class, f.manager::startPlannedGame);
            assertTrue(error.getMessage().contains("offline"));
            assertEquals(TestSessionState.READY, session.state());
            assertFalse(session.roster().isFrozen());
        }
    }

    @Test
    void preparationDeveloperDisconnectRestoresVacancyAndRequiresFreshBotAdmission()
            throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            var developer = f.player(UUID.randomUUID(), "developer");
            f.manager.joinDeveloper(1, developer);
            f.flush();
            f.manager.onPlayerDisconnect(developer, null);
            f.flush();
            assertEquals(TestSessionState.AUTHENTICATING, f.manager.activeSession().state());
            assertTrue(f.teams.live.isEmpty());
            assertTrue(
                    f.manager.activeSession().roster().snapshot().stream()
                            .noneMatch(s -> s.occupantType() == TestRoster.OccupantType.DEVELOPER));
            assertFalse(
                    f.manager
                            .observePreLogin("testbot0", f.ids.getFirst(), Instant.now())
                            .accepted());
            f.authenticate(0);
            f.flush();
            assertEquals(16, f.teams.live.size());
            assertTrue(f.manager.isReady());
        }
    }

    @Test
    void preparationBotDisconnectInvalidatesReadinessAndReconnectMustAuthenticateAgain()
            throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            UUID id = f.ids.getFirst();
            var bot = f.player(id, "testbot0");
            f.manager.onPlayerDisconnect(bot, null);
            f.flush();
            assertEquals(TestSessionState.AUTHENTICATING, f.manager.activeSession().state());
            assertFalse(f.manager.activeSession().roster().isComplete());
            assertTrue(f.teams.live.isEmpty());
            assertFalse(f.cached(id));
            assertFalse(f.manager.isAuthenticatedTestIdentity("testbot0", id));
            var now = Instant.now();
            var attempt = f.manager.observePreLogin("testbot0", id, now);
            assertFalse(f.manager.isReady());
            f.manager.confirmAuthMeLogin(attempt.binding(), "testbot0", now);
            assertTrue(f.cached(id));
            f.flush();
            assertTrue(f.manager.isReady());
            assertEquals(16, f.teams.live.size());
        }
    }

    @Test
    void oldConnectionQuitAndRunningQuitCannotReleaseCurrentPreparationOrFrozenRoster()
            throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            UUID id = f.ids.getFirst();
            var old = f.player(id, "testbot0");
            var current = f.player(id, "testbot0");
            f.manager.onPlayerDisconnect(old, null);
            assertTrue(f.manager.isReady());
            assertTrue(f.cached(id));
            session.start();
            f.manager.onPlayerDisconnect(current, null);
            assertEquals(TestSessionState.RUNNING, session.state());
            assertTrue(session.roster().isComplete());
            assertTrue(f.cached(id));
            assertEquals(16, f.teams.live.size());
        }
    }

    @Test
    void successfulStartWithoutRuntimeOwnershipFailsAndReleasesPreparation() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            session.start();
            var plan =
                    new TestEventPlan(
                            "single", List.of(new TestEventPlan.Round("tntrun", "trial")));
            var orchestrator = new TestEventOrchestrator(f.manager, plan);
            set(f.manager, "eventOrchestrator", orchestrator);
            f.manager.finishStart(
                    session,
                    orchestrator,
                    0,
                    new GameStartService.Result(true, "missing instance"),
                    null);
            assertEquals(TestSessionState.FAILED, session.state());
            assertTrue(f.teams.live.isEmpty());
            assertFalse(f.manager.isCleaningUp());
            assertFalse(f.cached(f.ids.getFirst()));
        }
    }

    @Test
    void explicitStopRetriesAFailedAutomaticCleanupImmediately() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            f.start(area);
            area.failPreload();
            f.flush();
            assertEquals(TestSessionState.FAILED, session.state());
            assertEquals(1, area.aborts);
            area.restore.complete(false);
            assertTrue(f.manager.isCleaningUp());
            area.restore = new CompletableFuture<>();
            var retry = f.manager.closeActiveSessionAsync().toCompletableFuture();
            assertFalse(retry.isDone());
            area.restore.complete(true);
            assertDoesNotThrow(retry::join);
            assertEquals(TestSessionState.CLOSED, session.state());
        }
    }

    @Test
    void developerCannotReplaceAnExistingGameplayOrSpectatorOwnership() throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            var developer = f.player(UUID.randomUUID(), "developer");
            var area = f.area();
            var playing = new ParticipantFixture(f.games);
            playing.claim(area, developer.getUniqueId());
            assertThrows(IllegalStateException.class, () -> f.manager.joinDeveloper(1, developer));
            playing.clear();
            ink.ziip.championshipscore.core.game.spectate.SpectatorFixture.assign(
                    f.games, developer.getUniqueId(), area);
            assertThrows(IllegalStateException.class, () -> f.manager.joinDeveloper(1, developer));
            assertFalse(f.manager.leaveDeveloperSpectator(developer));
            assertEquals(TestSessionState.READY, f.manager.activeSession().state());
            assertTrue(f.cached(f.ids.getFirst()));
            assertEquals(16, f.teams.live.size());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = GameRunMode.class,
            names = {"GAME", "EVENT"})
    void cleanupAndSpectatingCannotFollowAReusedArena(GameRunMode replacementMode)
            throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var first = f.area();
            var other = f.area();
            var old = first.currentRun();
            f.start(first, other);
            InstanceFixture.award(first, f.ids.getFirst(), 11);
            first.restore.complete(true);
            first.finish();
            assertFalse(old.restoration().isDone());
            assertTrue(first.isPostGamePending());
            f.flush();
            assertTrue(old.restoration().join());
            assertEquals(GameStageEnum.WAITING, first.getGameStageEnum());
            assertEquals(TestSessionState.RUNNING, session.state());
            first.prepareRunMode(replacementMode);
            var replacement = first.currentRun();
            InstanceFixture.award(first, f.ids.getFirst(), 90);
            var developer = f.player(UUID.randomUUID(), "observer");
            assertTrue(f.manager.spectateDeveloper(developer));
            assertSame(other, f.games.spectatorTarget);
            ink.ziip.championshipscore.core.game.spectate.SpectatorFixture.assign(
                    f.games, developer.getUniqueId(), first);
            assertFalse(f.manager.leaveDeveloperSpectator(developer));
            assertEquals(11D, f.manager.eventStandings().get(f.ids.getFirst()));
            var closed = f.manager.closeActiveSessionAsync().toCompletableFuture();
            assertEquals(0, first.aborts);
            assertEquals(1, other.aborts);
            assertFalse(closed.isDone());
            other.restore.complete(true);
            assertDoesNotThrow(closed::join);
            assertTrue(replacement.isCurrent());
            assertEquals(90D, replacement.points().get(f.ids.getFirst()));
            assertEquals(TestSessionState.CLOSED, session.state());
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = TestSessionMode.class,
            names = {"SINGLE_GAME", "EVENT"})
    void anEarlyPreloadFailureIsReplayedAfterStartAndWaitsForEveryRelease(TestSessionMode mode)
            throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready(mode);
            f.flush();
            var failed = f.area();
            var other = f.area();
            var start = f.beginStart(failed, other);
            failed.failPreload();
            f.flush();
            assertEquals(1, failed.aborts);
            assertEquals(0, other.aborts);
            start.complete(new GameStartService.Result(true, "both admitted"));
            assertEquals(TestSessionState.FAILED, session.state());
            assertEquals(1, failed.aborts);
            assertEquals(1, other.aborts);
            other.restore.complete(true);
            assertTrue(f.manager.isCleaningUp());
            assertEquals(16, f.teams.live.size());
            failed.restore.complete(true);
            assertFalse(f.manager.isCleaningUp());
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void withdrawalFailsAnUnattendedRoundEvenWhenAnotherCopyFinished() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var done = f.area();
            var waiting = f.area();
            f.start(done, waiting);
            done.restore.complete(true);
            done.finish();
            f.flush();
            var withdrawal = waiting.withdrawBeforeStart();
            assertEquals(TestSessionState.FAILED, session.state());
            assertTrue(f.manager.isCleaningUp());
            assertEquals(0, done.aborts);
            assertEquals(1, waiting.aborts);
            assertFalse(waiting.withdrawBeforeStart().join());
            waiting.restore.complete(true);
            assertTrue(withdrawal.join());
            assertFalse(f.manager.isCleaningUp());
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void rejectedTestSettlementFailsOnceWithoutInterruptingItsOwnRelease() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            var run = area.currentRun();
            f.start(area);
            f.rank.accepted = new CompletableFuture<>();
            InstanceFixture.award(area, f.ids.getFirst(), 9);
            area.finish();
            assertFalse(run.result().isDone());
            assertEquals(session.sessionId(), f.rank.context.ownerSessionId());
            assertTrue(f.rank.context.test());
            f.rank.accepted.complete(false);
            assertEquals(RunResult.FAILED, run.result().join());
            assertEquals(TestSessionState.FAILED, session.state());
            assertEquals(0, area.aborts);
            assertEquals(1, area.resets);
            assertTrue(f.manager.isCleaningUp());
            assertFalse(run.restoration().isDone());
            area.restore.complete(true);
            assertTrue(run.restoration().join());
            assertFalse(f.manager.isCleaningUp());
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void successfulResultWaitsForItsOwnArenaRestoreAndCannotReadReplacementPoints()
            throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            var finished = area.currentRun();
            f.start(area);
            InstanceFixture.award(area, f.ids.getFirst(), 12);
            area.finish();
            f.flush();
            assertFalse(finished.isCurrent());
            assertFalse(finished.restoration().isDone());
            assertEquals(TestSessionState.RUNNING, session.state());
            assertTrue(f.manager.eventStandings().isEmpty());
            set(area, "gameStageEnum", GameStageEnum.WAITING);
            area.prepareRunMode(GameRunMode.GAME);
            InstanceFixture.award(area, f.ids.getFirst(), 200);
            area.restore.complete(true);
            assertEquals(TestSessionState.COMPLETED, session.state());
            assertEquals(12D, f.manager.eventStandings().get(f.ids.getFirst()));
            assertDoesNotThrow(
                    () -> f.manager.closeActiveSessionAsync().toCompletableFuture().join());
            assertEquals(0, area.aborts);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void failedParticipantReleaseRetriesBeforeResetAndReopensTheSameRoster(boolean manualStop)
            throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            f.start(area);
            var run = area.currentRun();
            var team = f.teams.live.getFirst();
            var id = f.ids.getFirst();
            var registry = new ParticipantFixture(f.games);
            set(f.games, "plugin", f.plugin);
            set(f.plugin, "visibilityManager", new PlayerVisibilityManager(f.plugin));
            registry.claim(area, List.of(team), List.of(id));
            area.releaseFailures = 2;
            area.realAbort = true;
            var initial = run.restoration();
            if (manualStop) {
                var close = f.manager.closeActiveSessionAsync().toCompletableFuture();
                assertTrue(close.isCompletedExceptionally());
                assertEquals(RunResult.ABORTED, run.result().join());
            } else {
                area.finish();
                assertThrows(IllegalStateException.class, f::flush);
                assertEquals(RunResult.FINISHED, run.result().join());
                assertEquals(TestSessionState.FAILED, session.state());
            }
            assertTrue(initial.isCompletedExceptionally());
            assertTrue(f.manager.isCleaningUp());
            assertTrue(run.isCurrent());
            assertEquals(0, area.resets);
            assertSame(area, f.games.getBasePlayerArea(id));
            assertSame(area, f.games.getTeamCurrentArea(team));

            var stillBlocked = f.manager.closeActiveSessionAsync().toCompletableFuture();
            assertTrue(stillBlocked.isCompletedExceptionally());
            assertTrue(f.manager.isCleaningUp());
            assertEquals(0, area.resets);
            assertThrows(
                    IllegalStateException.class,
                    () -> registry.claim(area, List.of(team), List.of(id)));

            var retry = f.manager.closeActiveSessionAsync().toCompletableFuture();
            assertFalse(retry.isDone());
            assertEquals(1, area.resets);
            assertFalse(run.isCurrent());
            assertNull(f.games.getBasePlayerArea(id));
            assertNull(f.games.getTeamCurrentArea(team));
            area.restore.complete(true);
            assertDoesNotThrow(retry::join);
            assertEquals(TestSessionState.CLOSED, session.state());
            assertFalse(f.manager.isCleaningUp());
            assertTrue(f.teams.live.isEmpty());
            assertTrue(initial.isCompletedExceptionally());
            assertEquals(1, area.hooks);
            registry.claim(area, List.of(team), List.of(id));
            assertSame(area, f.games.getBasePlayerArea(id));
            assertSame(area, f.games.getTeamCurrentArea(team));
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void naturalRestoreFailureCanOnlyRetryTheOriginalIdleSlot(boolean reused) throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            f.start(area);
            area.finish();
            f.flush();
            area.restore.completeExceptionally(new IllegalStateException("world load failed"));
            assertEquals(TestSessionState.FAILED, session.state());
            assertTrue(f.manager.isCleaningUp());
            assertEquals(16, f.teams.live.size());
            assertEquals(1, area.resets);
            area.restore = new CompletableFuture<>();
            if (reused) {
                set(area, "gameStageEnum", GameStageEnum.WAITING);
                area.prepareRunMode(GameRunMode.EVENT);
                set(area, "gameStageEnum", GameStageEnum.LOADING);
            }
            var retry = f.manager.closeActiveSessionAsync().toCompletableFuture();
            if (reused) {
                assertTrue(retry.isDone());
                assertEquals(1, area.resets);
                assertEquals(GameRunMode.EVENT, area.getRunMode());
            } else {
                assertFalse(retry.isDone());
                assertEquals(2, area.resets);
                area.restore.complete(true);
            }
            assertDoesNotThrow(retry::join);
            assertEquals(0, area.aborts);
            assertEquals(TestSessionState.CLOSED, session.state());
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void closeDuringNaturalRestoreKeepsWaitingForTheOldRunOnly() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var area = f.area();
            f.start(area);
            area.finish();
            f.flush();
            var closing = f.manager.closeActiveSessionAsync().toCompletableFuture();
            assertFalse(closing.isDone());
            assertEquals(0, area.aborts);
            area.restore.complete(true);
            assertDoesNotThrow(closing::join);
            assertEquals(TestSessionState.CLOSED, session.state());
        }
    }

    @Test
    void stopWaitsForEveryRestoreAndNeverTouchesANewSession() throws Exception {
        try (var f = new Fixture()) {
            var session = f.ready();
            f.flush();
            var a = f.area();
            var b = f.area();
            f.start(a, b);
            var close = f.manager.closeActiveSessionAsync().toCompletableFuture();
            assertNull(f.manager.activeSession());
            assertSame(session, f.manager.sessionForStatus());
            assertTrue(f.manager.isCleaningUp());
            assertEquals(16, f.teams.live.size());
            assertTrue(f.cached(f.ids.get(0)));
            assertThrows(
                    IllegalStateException.class,
                    () -> f.manager.createSession(TestSessionMode.EVENT, roster()));
            a.restore.complete(true);
            assertFalse(close.isDone());
            assertEquals(16, f.teams.live.size());
            b.restore.complete(true);
            assertTrue(close.isDone());
            assertFalse(close.isCompletedExceptionally());
            assertFalse(f.manager.isCleaningUp());
            assertTrue(f.teams.live.isEmpty());
            assertFalse(f.cached(f.ids.get(0)));
            assertEquals(TestSessionState.CLOSED, session.state());
            assertNull(f.manager.sessionForStatus());
            var next = f.manager.createSession(TestSessionMode.EVENT, roster());
            f.flush();
            assertSame(next, f.manager.activeSession());
            assertEquals(TestSessionState.AUTHENTICATING, next.state());
            assertEquals(
                    TestAuthGateway.PreLoginStatus.REJECTED,
                    f.manager.observePreLogin("testbot0", f.ids.get(0), Instant.now()).status());
            assertEquals(
                    TestAuthGateway.PreLoginStatus.NOT_TEST_IDENTITY,
                    f.manager
                            .observePreLogin("ordinary", UUID.randomUUID(), Instant.now())
                            .status());
        }
    }

    @Test
    void stopDuringPendingStartFindsInstancesWhenTheStartEventuallySettles() throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            var pending = new CompletableFuture<GameStartService.Result>();
            set(
                    f.manager,
                    "pendingStart",
                    new TestSessionManager.PendingStart(f.manager.activeSession(), 3, pending));
            var close = f.manager.closeActiveSessionAsync().toCompletableFuture();
            var area = f.area();
            f.manager.track(area, f.teams.live);
            assertEquals(3, area.getExecutionContext().roundNumber());
            assertFalse(close.isDone());
            assertEquals(0, area.aborts);
            pending.complete(new GameStartService.Result(true, "late start"));
            assertEquals(1, area.aborts);
            assertFalse(close.isDone());
            area.restore.complete(true);
            assertTrue(close.isDone());
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void failedRestoreKeepsAdmissionClosedAndExplicitStopCanRetry() throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            var area = f.area();
            f.start(area);
            var close = f.manager.closeActiveSessionAsync().toCompletableFuture();
            area.restore.complete(false);
            assertTrue(close.isCompletedExceptionally());
            assertTrue(f.manager.isCleaningUp());
            assertEquals(16, f.teams.live.size());
            area.restore = new CompletableFuture<>();
            var retry = f.manager.closeActiveSessionAsync().toCompletableFuture();
            area.restore.complete(true);
            assertDoesNotThrow(retry::join);
            assertFalse(f.manager.isCleaningUp());
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void backgroundRestoreCompletionPublishesOnlyOnTheServerThread() throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            var area = f.area();
            f.start(area);
            var close = f.manager.closeActiveSessionAsync().toCompletableFuture();
            f.main = false;
            area.restore.complete(true);
            assertFalse(close.isDone());
            assertEquals(16, f.teams.live.size());
            f.main = true;
            f.flush();
            assertDoesNotThrow(close::join);
            assertTrue(f.teams.live.isEmpty());
        }
    }

    @Test
    void developerCanMoveLeaveAndRefillReadyRosterWithoutLeakingBotIdentity() throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            f.flush();
            Player developer = f.player(UUID.randomUUID(), "developer");
            UUID replaced = f.ids.get(0);
            f.manager.joinDeveloper(1, developer);
            assertFalse(f.cached(replaced));
            assertEquals(
                    TestAuthGateway.PreLoginStatus.REJECTED,
                    f.manager.observePreLogin("testbot0", replaced, Instant.now()).status());
            f.flush();
            assertEquals(16, f.teams.live.size());
            f.manager.joinDeveloper(2, developer);
            assertEquals(TestSessionState.AUTHENTICATING, f.manager.activeSession().state());
            assertTrue(f.teams.live.isEmpty());
            f.authenticate(0);
            f.flush();
            assertEquals(TestSessionState.READY, f.manager.activeSession().state());
            assertEquals("testbot4", f.manager.leaveDeveloper(2, developer));
            assertEquals(TestSessionState.AUTHENTICATING, f.manager.activeSession().state());
            assertTrue(f.teams.live.isEmpty());
            f.authenticate(4);
            f.flush();
            assertEquals(TestSessionState.READY, f.manager.activeSession().state());
            assertEquals(16, f.teams.live.size());
            assertTrue(f.teams.live.stream().allMatch(team -> team.getMembers().size() == 4));
            f.manager.closeActiveSessionAsync().toCompletableFuture().join();
            assertFalse(f.cached(replaced));
        }
    }

    @Test
    void staleMaterializationCannotReviveAReleasedDeveloperSeat() throws Exception {
        try (var f = new Fixture()) {
            f.ready();
            Player developer = f.player(UUID.randomUUID(), "developer");
            f.manager.joinDeveloper(1, developer);
            f.manager.leaveDeveloper(1, developer);
            f.flush();
            assertEquals(TestSessionState.AUTHENTICATING, f.manager.activeSession().state());
            assertTrue(f.teams.live.isEmpty());
            f.authenticate(0);
            f.flush();
            assertEquals(16, f.teams.live.size());
        }
    }

    private static TestRoster roster() {
        return TestRoster.fromBotUsernames(
                java.util.stream.IntStream.range(0, 64).mapToObj(i -> "testbot" + i).toList());
    }

    static final class Fixture implements AutoCloseable {
        final Object oldServer = field(Bukkit.class, "server").get(null);
        final TestPlugin plugin = allocate(TestPlugin.class);
        final FakeTeams teams = allocate(FakeTeams.class);
        final FakeGames games = allocate(FakeGames.class);
        final FakeRank rank = allocate(FakeRank.class);
        final PlayerManager players = new PlayerManager(null);
        final TestSessionManager manager =
                new TestSessionManager(
                        plugin,
                        ink.ziip.championshipscore.core.test.auth.TestIdentityReservations
                                .inMemory(),
                        (name, uuid) -> false);
        final List<UUID> ids = new ArrayList<>();
        final Map<UUID, Player> online = new HashMap<>();
        final Map<UUID, org.bukkit.World> worlds = new HashMap<>();
        final ArrayDeque<Runnable> queue = new ArrayDeque<>();
        boolean main = true;

        Fixture() throws Exception {
            teams.live = new ArrayList<>();
            new ParticipantFixture(games);
            var scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (m.getName().equals("runTask")
                                        || m.getName().equals("runTaskLater")) {
                                    queue.add((Runnable) a[1]);
                                    return proxy(BukkitTask.class, (p2, m2, a2) -> null);
                                }
                                if (m.getName().equals("runTaskTimer")) {
                                    return proxy(BukkitTask.class, (p2, m2, a2) -> null);
                                }
                                throw new AssertionError(m.getName());
                            });
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "isPrimaryThread" -> main;
                                        case "getPlayer" -> online.get(a[0]);
                                        case "getWorld" -> worlds.get(a[0]);
                                        case "getScheduler" -> scheduler;
                                        default -> throw new AssertionError(m.getName());
                                    });
            field(Bukkit.class, "server").set(null, server);
            set(plugin, "server", server);
            set(plugin, "logger", java.util.logging.Logger.getAnonymousLogger());
            set(plugin, "isEnabled", true);
            set(plugin, "loaded", true);
            set(plugin, "teamManager", teams);
            set(plugin, "playerManager", players);
            set(plugin, "gameManager", games);
            set(games, "plugin", plugin);
            set(plugin, "rankManager", rank);
            rank.accepted = CompletableFuture.completedFuture(true);
            manager.load();
        }

        TestSession ready() {
            return ready(TestSessionMode.SINGLE_GAME);
        }

        TestSession ready(TestSessionMode mode) {
            var plan = new TestSessionPlan("tntrun", "trial", "idle");
            var s =
                    mode == TestSessionMode.EVENT
                            ? manager.createEventSession(
                                    roster(),
                                    plan,
                                    new TestEventPlan(
                                            "event",
                                            List.of(new TestEventPlan.Round("tntrun", "trial"))))
                            : manager.createSession(mode, roster(), plan);
            for (int i = 0; i < 64; i++) authenticate(i);
            return s;
        }

        void authenticate(int i) {
            UUID id = UUID.randomUUID();
            if (ids.size() > i) ids.set(i, id);
            else ids.add(id);
            Instant now = Instant.now();
            String name = "testbot" + i;
            TestLeaseFixture.grant(manager, name, id, now.plusSeconds(3600), now);
            var attempt = manager.observePreLogin(name, id, now);
            manager.confirmAuthMeLogin(attempt.binding(), name, now);
        }

        Player player(UUID id, String name) {
            var worldId = UUID.randomUUID();
            var world =
                    proxy(
                            org.bukkit.World.class,
                            (p, m, a) -> {
                                if (m.getName().equals("getUID")) return worldId;
                                throw new AssertionError(m.getName());
                            });
            worlds.put(worldId, world);
            var inventory =
                    proxy(
                            org.bukkit.inventory.PlayerInventory.class,
                            (p, m, a) -> {
                                if (m.getName().equals("getStorageContents"))
                                    return new org.bukkit.inventory.ItemStack[36];
                                if (m.getName().equals("getArmorContents"))
                                    return new org.bukkit.inventory.ItemStack[4];
                                if (m.getName().equals("getItemInOffHand")) return null;
                                if (m.getName().startsWith("set")) return null;
                                throw new AssertionError(m.getName());
                            });
            var enderChest =
                    proxy(
                            org.bukkit.inventory.Inventory.class,
                            (p, m, a) -> {
                                if (m.getName().equals("getContents"))
                                    return new org.bukkit.inventory.ItemStack[27];
                                if (m.getName().equals("setContents")) return null;
                                throw new AssertionError(m.getName());
                            });
            var player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getName" -> name;
                                        case "isOnline" -> true;
                                        case "kick" -> null;
                                        case "teleport" -> true;
                                        case "setGameMode",
                                                "setLevel",
                                                "setTotalExperience",
                                                "setExp",
                                                "setFoodLevel",
                                                "setSaturation",
                                                "setExhaustion",
                                                "setFireTicks",
                                                "setFallDistance",
                                                "setFlySpeed",
                                                "setWalkSpeed",
                                                "setAllowFlight",
                                                "setFlying",
                                                "setHealth",
                                                "setItemOnCursor" ->
                                                null;
                                        case "removePotionEffect", "addPotionEffect" -> true;
                                        case "getLocation" ->
                                                new org.bukkit.Location(world, 1, 65, 2, 30, 10);
                                        case "getInventory" -> inventory;
                                        case "getEnderChest" -> enderChest;
                                        case "getItemOnCursor" -> null;
                                        case "getActivePotionEffects" -> java.util.Set.of();
                                        case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
                                        case "getLevel",
                                                "getTotalExperience",
                                                "getFoodLevel",
                                                "getFireTicks" ->
                                                0;
                                        case "getExp",
                                                "getSaturation",
                                                "getExhaustion",
                                                "getFallDistance",
                                                "getFlySpeed",
                                                "getWalkSpeed" ->
                                                0F;
                                        case "getHealth", "getMaxHealth" -> 20D;
                                        case "getAllowFlight", "isFlying" -> false;
                                        default -> throw new AssertionError(m.getName());
                                    });
            online.put(id, player);
            return player;
        }

        FakeArea area() throws Exception {
            var area = allocate(FakeArea.class);
            set(
                    plugin,
                    "dailyManager",
                    new ink.ziip.championshipscore.core.daily.DailyManager(plugin, null));
            area.restore = new CompletableFuture<>();
            set(area, "plugin", plugin);
            set(area, "scheduler", plugin.getServer().getScheduler());
            set(area, "gameStageEnum", GameStageEnum.WAITING);
            set(area, "gameTypeEnum", GameTypeEnum.TNTRun);
            var config = new TestMapConfig(plugin, GameTypeEnum.TNTRun, "trial");
            config.setAreaName("trial");
            set(area, "gameConfig", config);
            InstanceFixture.enableReset(area);
            var owner = manager.activeSession();
            area.prepareRunMode(
                    owner != null && owner.mode() == TestSessionMode.EVENT
                            ? GameRunMode.TEST_EVENT
                            : GameRunMode.TEST);
            set(area, "gameStageEnum", GameStageEnum.LOADING);
            return area;
        }

        void start(FakeArea... areas) throws Exception {
            var pending = beginStart(areas);
            pending.complete(new GameStartService.Result(true, "admitted"));
        }

        CompletableFuture<GameStartService.Result> beginStart(FakeArea... areas) throws Exception {
            var session = manager.activeSession();
            session.start();
            var plan =
                    new TestEventPlan(
                            "single", List.of(new TestEventPlan.Round("tntrun", "trial")));
            var orchestrator = new TestEventOrchestrator(manager, plan);
            set(manager, "eventOrchestrator", orchestrator);
            var pending = new CompletableFuture<GameStartService.Result>();
            set(manager, "pendingStart", new TestSessionManager.PendingStart(session, 1, pending));
            pending.whenComplete(
                    (outcome, failure) ->
                            manager.finishStart(session, orchestrator, 0, outcome, failure));
            for (var area : areas) {
                manager.track(area, teams.live);
                assertEquals(session.sessionId(), area.getExecutionContext().ownerSessionId());
            }
            return pending;
        }

        boolean cached(UUID id) throws Exception {
            return ((Map<?, ?>) field(PlayerManager.class, "cachedPlayers").get(players))
                    .containsKey(id);
        }

        void flush() {
            while (!queue.isEmpty()) queue.removeFirst().run();
        }

        public void close() throws Exception {
            field(Bukkit.class, "server").set(null, oldServer);
        }
    }

    static class FakeTeams extends TeamManager {
        List<ChampionshipTeam> live;

        FakeTeams() {
            super(null);
        }

        @Override
        public synchronized ChampionshipTeam createTransientTeam(
                String id, String name, String color, String code, Set<UUID> ids) {
            ChampionshipTeam team = new FakeTeam(name, ids);
            live.add(team);
            return team;
        }

        @Override
        public synchronized void removeTransientTeams(Collection<ChampionshipTeam> teams) {
            live.removeAll(teams);
        }

        @Override
        public boolean isTransientTeam(ChampionshipTeam team) {
            return live.contains(team);
        }
    }

    static class FakeTeam extends ChampionshipTeam {
        FakeTeam(String name, Set<UUID> members) {
            super(-1, name, "RED", "#ff0000", members, null);
        }
    }

    static class FakeRank extends RankManager {
        CompletableFuture<Boolean> accepted;
        GameExecutionContext context;

        FakeRank() {
            super(null);
        }

        @Override
        public CompletionStage<Boolean> addPlayerPointsBatch(
                Collection<PointSubmission> rows, GameExecutionContext context) {
            this.context = context;
            return accepted;
        }
    }

    static class FakeGames extends GameManager {
        ArenaSlot<?> spectatorTarget;

        FakeGames() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        @Override
        public boolean spectateArea(Player developer, ArenaSlot<?> instance) {
            spectatorTarget = instance;
            return true;
        }
    }

    static class FakeArea extends TestArena {
        CompletableFuture<Boolean> restore;
        int aborts;
        int resets;
        int releaseFailures;
        int hooks;
        boolean realAbort;

        @Override
        public void endGame() {}

        FakeArea() {
            super(null, null);
        }

        @Override
        protected Collection<org.bukkit.Location> getStartPreloadLocations() {
            return List.of();
        }

        @Override
        protected org.bukkit.Location resolveIntroductionSpawnPoint() {
            return null;
        }

        void failPreload() {
            var gate = new CompletableFuture<Void>();
            preload().coordinate(gate);
            startGamePreparationAfterPreload();
            gate.completeExceptionally(new IllegalStateException("preload failed"));
        }

        void finish() {
            beginPostGameSettlement();
            settleLocalGame(null, () -> {});
        }

        @Override
        protected void onPostGameSettlement(boolean nextRound) {
            hooks++;
        }

        @Override
        public void releaseAllSpectators() {
            if (releaseFailures > 0) {
                releaseFailures--;
                throw new IllegalStateException("failed to return spectator");
            }
            super.releaseAllSpectators();
        }

        @Override
        public void resetArea() {
            resets++;
            try {
                set(
                        field(ArenaSlot.class, "mapLifecycle").get(this),
                        "activeMapOperation",
                        restore);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        protected void logGame(java.util.logging.Level level, String event, String message) {}

        @Override
        public CompletableFuture<Boolean> abortAndReset() {
            aborts++;
            return realAbort ? super.abortAndReset() : restore;
        }
    }
}

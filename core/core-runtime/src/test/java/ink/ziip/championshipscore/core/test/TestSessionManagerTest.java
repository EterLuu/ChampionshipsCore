package ink.ziip.championshipscore.core.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.support.TestLeaseFixture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.util.UUID;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class TestSessionManagerTest {
    @org.junit.jupiter.api.BeforeEach
    void enableGameTestsForFixture() {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = true;
    }

    @Test
    void disabledGateBlocksAdmissionButPreservesHistoricalDenialsAndCleanup(
            @TempDir java.nio.file.Path dir) {
        var file = dir.resolve("identities.tsv");
        var manager =
                new TestSessionManager(
                        null,
                        new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(
                                file));
        var now = java.time.Instant.now();
        UUID id = UUID.randomUUID();
        var session = manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(600), now);
        var attempt = manager.observePreLogin("testbot0", id, now);
        manager.confirmAuthMeLogin(attempt.binding(), "testbot0", now);

        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = false;
        assertFalse(manager.isEnabled());
        assertFalse(manager.isAuthenticatedTestIdentity("testbot0", id));
        assertFalse(manager.hasUsableReconnectLease("testbot0", id));
        assertFalse(manager.observePreLogin("testbot0", id, now).accepted());
        assertThrows(
                IllegalStateException.class,
                () -> manager.confirmAuthMeLogin(attempt.binding(), "testbot0", now));
        assertThrows(
                IllegalStateException.class,
                () ->
                        TestLeaseFixture.grant(
                                manager, "testbot1", UUID.randomUUID(), now.plusSeconds(600), now));
        assertThrows(IllegalStateException.class, manager::startPlannedGame);
        manager.closeActiveSessionAsync().toCompletableFuture().join();
        assertEquals(TestSessionState.CLOSED, session.state());
        assertNull(manager.activeSession());
        var restarted =
                new TestSessionManager(
                        null,
                        new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(
                                file));
        for (var mode : TestSessionMode.values())
            assertThrows(
                    IllegalStateException.class, () -> restarted.createSession(mode, roster()));
        assertEquals(
                ink.ziip.championshipscore.core.test.auth.TestAuthGateway.PreLoginStatus.REJECTED,
                restarted.observePreLogin("renamed", id, now).status());
        assertEquals(
                ink.ziip.championshipscore.core.test.auth.TestAuthGateway.PreLoginStatus.REJECTED,
                restarted.observePreLogin("testbot0", UUID.randomUUID(), now).status());
        assertEquals(
                ink.ziip.championshipscore.core.test.auth.TestAuthGateway.PreLoginStatus
                        .NOT_TEST_IDENTITY,
                restarted.observePreLogin("ordinary", UUID.randomUUID(), now).status());
        ink.ziip.championshipscore.core.config.CCConfig.TEST_ENABLED = null;
        assertThrows(
                IllegalStateException.class,
                () -> restarted.createSession(TestSessionMode.SINGLE_GAME, roster()));
    }

    @Test
    void restartedManagerRejectsOldNamesAndRenamedUuidsUntilNewTrustedLease(
            @TempDir java.nio.file.Path dir) {
        var file = dir.resolve("identities.tsv");
        var manager =
                new TestSessionManager(
                        null,
                        new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(
                                file));
        var now = java.time.Instant.now();
        UUID id = UUID.randomUUID();
        manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(600), now);
        var attempt = manager.observePreLogin("testbot0", id, now);
        manager.confirmAuthMeLogin(attempt.binding(), "testbot0", now);
        // A new manager models process loss: no old session or lease can survive.
        var restarted =
                new TestSessionManager(
                        null,
                        new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(
                                file));
        assertEquals(
                ink.ziip.championshipscore.core.test.auth.TestAuthGateway.PreLoginStatus.REJECTED,
                restarted.observePreLogin("testbot0", UUID.randomUUID(), now).status());
        assertEquals(
                ink.ziip.championshipscore.core.test.auth.TestAuthGateway.PreLoginStatus.REJECTED,
                restarted.observePreLogin("renamed", id, now).status());
        assertEquals(
                ink.ziip.championshipscore.core.test.auth.TestAuthGateway.PreLoginStatus
                        .NOT_TEST_IDENTITY,
                restarted.observePreLogin("ordinary", UUID.randomUUID(), now).status());
        assertTrue(restarted.requiresTestDisconnect("testbot0", id));
        assertTrue(restarted.requiresTestDisconnect("renamed", id));
        assertFalse(restarted.requiresTestDisconnect("testbot0", UUID.randomUUID()));
        restarted.createSession(TestSessionMode.SINGLE_GAME, roster());
        TestLeaseFixture.grant(restarted, "testbot0", id, now.plusSeconds(600), now);
        assertFalse(restarted.requiresTestDisconnect("testbot0", id));
        assertFalse(restarted.observePreLogin("testbot0", UUID.randomUUID(), now).accepted());
        var returned = restarted.observePreLogin("testbot0", id, now);
        assertFalse(restarted.isAuthenticatedTestIdentity("testbot0", id));
        restarted.confirmAuthMeLogin(returned.binding(), "testbot0", now);
        assertTrue(restarted.isAuthenticatedTestIdentity("testbot0", id));
    }

    @Test
    void failedReservationWriteRevokesTheUnpublishedLease(@TempDir java.nio.file.Path dir)
            throws Exception {
        var parent = dir.resolve("blocked");
        java.nio.file.Files.writeString(parent, "file");
        var manager =
                new TestSessionManager(
                        null,
                        new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(
                                parent.resolve("ids.tsv")));
        var session = manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        var now = java.time.Instant.now();
        UUID id = UUID.randomUUID();
        assertThrows(
                java.io.UncheckedIOException.class,
                () -> TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(60), now));
        assertEquals(0, session.identities().size());
        assertFalse(manager.observePreLogin("testbot0", id, now).accepted());
        java.nio.file.Files.delete(parent);
        TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(60), now);
        assertTrue(manager.observePreLogin("testbot0", id, now).accepted());
    }

    @Test
    void createsOnlyOneAuthenticationPendingSession() {
        TestSessionManager manager = new TestSessionManager(null);
        TestSession first = manager.createSession(TestSessionMode.SINGLE_GAME, roster());

        assertEquals(TestSessionState.AUTHENTICATING, first.state());
        assertNotNull(manager.activeSession());
        assertThrows(
                IllegalStateException.class,
                () -> manager.createSession(TestSessionMode.EVENT, roster()));
    }

    @Test
    void formalIdentityConflictRejectsLeaseBeforePersistentReservation() {
        var reservations =
                ink.ziip.championshipscore.core.test.auth.TestIdentityReservations.inMemory();
        TestSessionManager manager =
                new TestSessionManager(null, reservations, (name, uuid) -> true);
        manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        UUID id = UUID.randomUUID();
        var now = java.time.Instant.now();

        assertThrows(
                IllegalArgumentException.class,
                () -> TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(60), now));
        assertFalse(reservations.contains("testbot0", id));
        assertNull(manager.activeSession().identities().snapshot("testbot0"));
    }

    @Test
    void identityVerificationFailureFailsClosedBeforeLeaseRegistration() {
        var reservations =
                ink.ziip.championshipscore.core.test.auth.TestIdentityReservations.inMemory();
        TestSessionManager manager =
                new TestSessionManager(
                        null,
                        reservations,
                        (name, uuid) -> {
                            throw new IllegalStateException("identity store unavailable");
                        });
        manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        UUID id = UUID.randomUUID();
        var now = java.time.Instant.now();

        assertThrows(
                IllegalStateException.class,
                () -> TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(60), now));
        assertFalse(reservations.contains("testbot0", id));
        assertNull(manager.activeSession().identities().snapshot("testbot0"));
    }

    @Test
    void closeRevokesLeasesAndReleasesTheSession() {
        TestSessionManager manager = new TestSessionManager(null);
        TestSession session = manager.createSession(TestSessionMode.EVENT, roster());
        UUID expected = UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        TestLeaseFixture.grant(manager, "testbot0", expected, now.plusSeconds(60), now);

        manager.closeActiveSession();

        assertEquals(TestSessionState.CLOSED, session.state());
        assertEquals(0, session.identities().size());
        assertNull(manager.activeSession());
    }

    @Test
    void unloadIsIdempotentAndDoesNotRestoreMemoryState() {
        TestSessionManager manager = new TestSessionManager(null);
        TestSession session = manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        java.time.Instant now = java.time.Instant.now();
        TestLeaseFixture.grant(manager, "testbot0", UUID.randomUUID(), now.plusSeconds(60), now);

        manager.unload();
        manager.unload();
        manager.load();

        assertEquals(TestSessionState.CLOSED, session.state());
        assertEquals(0, session.identities().size());
        assertNull(manager.activeSession());
    }

    @Test
    void authBoundaryMarksOnlyAuthenticatedTestPlayersAsEphemeral() {
        TestSessionManager manager = new TestSessionManager(null);
        UUID expected = UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        TestSession session = manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        TestLeaseFixture.grant(manager, "testbot0", expected, now.plusSeconds(60), now);

        assertNull(session.identities().snapshot("ordinary"));
        var preLogin = manager.observePreLogin("testbot0", expected, now);
        assertTrue(preLogin.accepted());
        var binding = preLogin.binding();
        assertTrue(manager.ownsLogin(binding, now));
        assertFalse(
                manager.ownsLogin(
                        new TestIdentityRegistry.BindingSnapshot(
                                UUID.randomUUID(),
                                binding.generation(),
                                binding.username(),
                                expected,
                                expected,
                                binding.expiresAt(),
                                binding.state()),
                        now));
        assertFalse(
                manager.ownsLogin(
                        new TestIdentityRegistry.BindingSnapshot(
                                binding.sessionId(),
                                binding.generation() + 1,
                                binding.username(),
                                expected,
                                expected,
                                binding.expiresAt(),
                                binding.state()),
                        now));
        assertFalse(manager.isAuthenticatedTestIdentity("testbot0", expected));
        manager.confirmAuthMeLogin(binding, "testbot0", now);
        assertTrue(manager.isAuthenticatedTestIdentity("testbot0", expected));
    }

    @Test
    void replacingConnectionWithTheSameUuidInvalidatesEarlierObservation() {
        var manager = new TestSessionManager(null);
        var now = java.time.Instant.now();
        var id = UUID.randomUUID();
        manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        TestLeaseFixture.grant(manager, "testbot0", id, now.plusSeconds(60), now);
        var first = manager.observePreLogin("testbot0", id, now).binding();
        var current = manager.observePreLogin("testbot0", id, now).binding();
        assertFalse(manager.ownsLogin(first, now));
        assertTrue(manager.ownsLogin(current, now));
        assertThrows(
                IllegalStateException.class,
                () -> manager.confirmAuthMeLogin(first, "testbot0", now));
        manager.confirmAuthMeLogin(current, "TestBot0", now);
        assertFalse(manager.ownsLogin(current, now));
        assertThrows(
                IllegalStateException.class,
                () -> manager.confirmAuthMeLogin(current, "testbot0", now));
    }

    @Test
    void authenticatingAllBoundBotsTransitionsToReadyWithoutFormalTeams() {
        TestSessionManager manager = new TestSessionManager(null);
        TestSession session = manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        java.time.Instant now = java.time.Instant.now();
        for (int index = 0; index < TestRoster.TOTAL_SEATS; index++) {
            String name = "testbot" + index;
            UUID expected = UUID.randomUUID();
            TestLeaseFixture.grant(manager, name, expected, now.plusSeconds(60), now);
            var attempt = manager.observePreLogin(name, expected, now);
            manager.confirmAuthMeLogin(attempt.binding(), name, now);
        }

        assertEquals(TestSessionState.READY, session.state());
        assertTrue(session.roster().isComplete());
        assertTrue(manager.transientTeams().isEmpty());
    }

    @Test
    void signedLeaseIsConsumedOnceAndBindsTheActiveSession() {
        ink.ziip.championshipscore.core.config.CCConfig.TEST_AUTH_SERVER_ID = "core-test";
        ink.ziip.championshipscore.core.config.CCConfig.TEST_AUTH_HMAC_SECRET =
                "isolated-test-signing-key-32-bytes-minimum";
        TestSessionManager manager = new TestSessionManager(null);
        TestSession session = manager.createSession(TestSessionMode.SINGLE_GAME, roster());
        java.time.Instant now = java.time.Instant.ofEpochSecond(1000);
        UUID profile = UUID.randomUUID();
        var claims =
                new ink.ziip.championshipscore.auth.TestLeaseToken.Claims(
                        "core-test",
                        session.sessionId(),
                        session.generation(),
                        "testbot0",
                        profile,
                        1600,
                        "abcdefghijklmnop");
        String token =
                ink.ziip.championshipscore.auth.TestLeaseToken.sign(
                        claims,
                        ink.ziip.championshipscore.core.config.CCConfig.TEST_AUTH_HMAC_SECRET);

        manager.registerSignedLease(token, now);
        assertEquals(profile, session.identities().snapshot("testbot0").expectedProfileUuid());
        assertThrows(IllegalStateException.class, () -> manager.registerSignedLease(token, now));
    }

    @Test
    void observationStopOnlyReleasesNewIdentityReservations(@TempDir java.nio.file.Path dir) {
        var file = dir.resolve("reservations.tsv");
        var reservations =
                new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(file);
        var manager = new TestSessionManager(null, reservations);
        var previous = UUID.randomUUID();
        var fresh = UUID.randomUUID();
        reservations.reserveAll(java.util.Map.of("bot01", previous));
        manager.createSession(
                TestSessionMode.OBSERVE, TestRoster.observe(java.util.List.of("bot01", "bot02")));
        var now = java.time.Instant.now();
        TestLeaseFixture.grant(manager, "bot01", previous, now.plusSeconds(60), now);
        TestLeaseFixture.grant(manager, "bot02", fresh, now.plusSeconds(60), now);
        assertTrue(reservations.containsUuid(fresh));
        manager.closeActiveSessionAsync().toCompletableFuture().join();
        var reloaded = new ink.ziip.championshipscore.core.test.auth.TestIdentityReservations(file);
        assertFalse(reloaded.contains("bot02", fresh));
        assertTrue(reloaded.containsUuid(previous));
        assertFalse(manager.hasTestLease("bot01"));
    }

    private static TestRoster roster() {
        return TestRoster.fromBotUsernames(
                java.util.stream.IntStream.range(0, TestRoster.TOTAL_SEATS)
                        .mapToObj(index -> "testbot" + index)
                        .toList());
    }
}

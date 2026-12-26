package ink.ziip.championshipscore.core.command.game;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import ink.ziip.championshipscore.auth.TestLeaseToken;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.test.TestEventPlan;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class TestSessionControlTest {
    private final TestSessionManager manager = new TestSessionManager(null);
    private final TestSessionControl control =
            new TestSessionControl(
                    manager,
                    name ->
                            new TestEventPlan(
                                    name, List.of(new TestEventPlan.Round("bingo", "area"))));

    @BeforeEach
    void enable() {
        CCConfig.TEST_ENABLED = true;
    }

    private JsonObject command(String action, String... args) {
        var result = JsonParser.parseString(control.execute(args)).getAsJsonObject();
        assertEquals(action, result.get("action").getAsString(), result::toString);
        return result;
    }

    @Test
    void synchronousRepliesExposeOwnedStatusAndPendingRoundWithoutReadingLocalizedMessages() {
        command("none", "status");
        var created =
                command("created", "single", "start", "bingo", "area", "idle", "EASY", "NONE");
        String id = created.get("sessionId").getAsString();
        assertEquals(manager.activeSession().sessionId(), UUID.fromString(id));
        assertEquals(BingoDifficulty.EASY, manager.activeSession().plan().variant().difficulty());
        var s = command("status", "status").getAsJsonObject("session");
        assertEquals(id, s.get("sessionId").getAsString());
        assertEquals("AUTHENTICATING", s.get("state").getAsString());
        assertEquals("SINGLE_GAME", s.get("mode").getAsString());
        for (String field : List.of("bound", "transientTeams", "standings", "webLeases"))
            assertEquals(0, s.get(field).getAsInt());
        assertFalse(s.get("leaseFailed").getAsBoolean());
        assertFalse(s.get("cleanupFailed").getAsBoolean());
        assertEquals(-1, s.get("eventRound").getAsInt());
        assertEquals(id, command("stop", "stop", "--confirm", id).get("sessionId").getAsString());
        command("none", "status");
    }

    @Test
    void onlyExplicitOverridesReplaceTheProfileEvenWhenEqualToTheDefault() {
        var lite =
                new BingoVariantRules(BingoMode.POINTS, BingoDifficulty.LITE, 1, BingoRemix.NONE);
        var plans =
                new TestSessionControl(
                        manager,
                        name ->
                                new TestEventPlan(
                                        name,
                                        List.of(
                                                new TestEventPlan.Round("bingo", "area", lite),
                                                new TestEventPlan.Round("bingo", "area"))));
        var session = plans.create(new String[] {"event", "start", "bingo-return"});
        assertEquals(lite, session.eventPlan().rounds().getFirst().variant());
        manager.closeActiveSession();
        var override =
                plans.create(new String[] {"event", "start", "bingo-return", "NORMAL", "NONE"});
        assertTrue(
                override.eventPlan().rounds().stream()
                        .allMatch(round -> BingoVariantRules.FIXED_POINTS.equals(round.variant())));
    }

    @Test
    void previousSessionCannotMutateAnyPartOfAReplacement() {
        String old =
                command("created", "event", "start", "bingo-return").get("sessionId").getAsString();
        command("stop", "stop", "--confirm", old);
        command("created", "event", "start", "bingo-return", "HARD", "NETHER");
        var next = manager.activeSession();
        assertNotEquals(old, next.sessionId().toString());
        var variant = next.eventPlan().rounds().getFirst().variant();
        assertEquals(BingoDifficulty.HARD, variant.difficulty());
        assertEquals(BingoRemix.NETHER, variant.remix());
        for (String[] args :
                List.of(
                        new String[] {"lease", "web", old},
                        new String[] {"run", old},
                        new String[] {"stop", "--confirm", old})) {
            assertEquals(
                    "test session changed", command("error", args).get("message").getAsString());
            assertSame(next, manager.activeSession());
        }
    }

    @Test
    void missingIdMissingConfirmationInvalidPlansAndDisabledTestsFailClosed() {
        command("error", "single", "start", "bingo");
        command("error", "event", "start", "bingo-return", "oops");
        assertNull(manager.status());
        var id =
                command("created", "event", "start", "bingo-return").get("sessionId").getAsString();
        command("error", "event", "start", "bingo-return");
        command("error", "stop", "--confirm");
        command("error", "stop", id);
        command("error", "stop", "not-confirm", id);
        command("error", "lease", "web");
        command("error", "run");
        command("error", "status", id);
        command("error", "join", "1");
        CCConfig.TEST_ENABLED = false;
        command("error", "lease", "web", id);
        command("error", "run", id);
        command("stop", "stop", "--confirm", id);
        command("error", "single", "start", "bingo", "area");
        command("none", "status");
    }

    private String token(String id, String name, UUID uuid) {
        CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET =
                "sandbox-lease-test-secret-of-at-least-32-bytes";
        var claims =
                new TestLeaseToken.Claims(
                        "cc-core",
                        UUID.fromString(id),
                        1,
                        name,
                        uuid,
                        java.time.Instant.now().plusSeconds(3600).getEpochSecond(),
                        UUID.randomUUID().toString());
        return TestLeaseToken.sign(
                claims,
                TestLeaseToken.deriveSecretFromCoreSecret(
                        CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET));
    }

    @Test
    void observationAuthenticatesPartialAndLateSpectatorRostersWithoutOwningFormalTeams() {
        command("error", "observe", "start", "0");
        command("error", "observe", "start", "3", "invalid!");
        var id =
                command("created", "observe", "start", "2", "autobot", "27")
                        .get("sessionId")
                        .getAsString();
        var session = manager.activeSession();
        assertEquals("OBSERVE", manager.status().mode().name());
        for (String name : List.of("autobot27", "autobot28", "specbot00")) {
            var uuid = UUID.randomUUID();
            String signed = token(id, name, uuid);
            command("error", "lease-token", signed, UUID.randomUUID().toString());
            command("error", "lease-token", signed + "X", id);
            assertFalse(manager.hasTestLease(name));
            command("lease-token", "lease-token", signed, id);
            command("error", "lease-token", signed, id);
            assertTrue(manager.hasTestLease(name));
            assertFalse(manager.isReady());
            var now = java.time.Instant.now();
            assertFalse(manager.observePreLogin(name, UUID.randomUUID(), now).accepted());
            var login = manager.observePreLogin(name, uuid, now);
            assertTrue(login.accepted());
            assertEquals(0, manager.telemetryExpiryMillis(name, uuid));
            manager.confirmAuthMeLogin(login.binding(), name, now);
            assertTrue(manager.telemetryExpiryMillis(name, uuid) > now.toEpochMilli());
            assertEquals(0, manager.telemetryExpiryMillis(name, UUID.randomUUID()));
            assertFalse(manager.ownsRosterMember(uuid));
            assertEquals(!name.equals("autobot27"), manager.isReady());
        }
        assertEquals(3, manager.status().bound());
        assertTrue(manager.materializeTransientTeams().isEmpty());
        assertEquals(0, manager.status().transientTeams());
        command("error", "run", id);
        command("stop", "stop", "--confirm", id);
        command("none", "status");
        assertEquals(0, session.identities().size());
        assertFalse(manager.hasTestLease("specbot00"));
        assertEquals(
                "NOT_TEST_IDENTITY",
                manager.observePreLogin("specbot00", UUID.randomUUID(), java.time.Instant.now())
                        .status()
                        .name());
    }

    @Test
    void jsonSignedRegistrationPreservesFixedSeatChecks() {
        for (String[] args :
                List.of(
                        new String[] {"single", "start", "bingo", "area"},
                        new String[] {"event", "start", "profile"})) {
            var id = command("created", args).get("sessionId").getAsString();
            command("error", "lease-token", token(id, "specbot00", UUID.randomUUID()), id);
            command("lease-token", "lease-token", token(id, "autobot00", UUID.randomUUID()), id);
            assertEquals(64, manager.activeSession().roster().snapshot().size());
            assertTrue(manager.hasTestLease("autobot00"));
            command("stop", "stop", "--confirm", id);
            assertFalse(manager.hasTestLease("autobot00"));
        }
    }
}

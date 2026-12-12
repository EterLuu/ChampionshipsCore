package ink.ziip.championshipscore.api.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

class TestIdentityRegistryTest {
    @Test
    void onlyTheServerObservedUuidCanAuthenticateTheLease() {
        UUID session = UUID.randomUUID();
        UUID expected = UUID.randomUUID();
        TestIdentityRegistry registry = new TestIdentityRegistry();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        registry.registerAll(
                List.of(
                        new TestIdentityRegistry.Lease(
                                session, 1, "TestBot", expected, now.plusSeconds(60))),
                now,
                () -> {});

        assertThrows(
                IllegalStateException.class,
                () -> registry.bindObserved(session, 1, "testbot", UUID.randomUUID(), now));
        TestIdentityRegistry.BindingSnapshot binding =
                registry.bindObserved(session, 1, "TESTBOT", expected, now);
        assertEquals(expected, binding.observedUuid());
        assertEquals(TestIdentityRegistry.BindingState.OBSERVED, binding.state());
        binding = registry.markAuthenticated(session, 1, "TESTBOT", expected, now);
        assertEquals(TestIdentityRegistry.BindingState.AUTHENTICATED, binding.state());
    }

    @Test
    void rejectsStaleGenerationAndExpiredLease() {
        UUID session = UUID.randomUUID();
        UUID expected = UUID.randomUUID();
        TestIdentityRegistry registry = new TestIdentityRegistry();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        registry.registerAll(
                List.of(
                        new TestIdentityRegistry.Lease(
                                session, 2, "botone", expected, now.plusSeconds(1))),
                now,
                () -> {});

        assertThrows(
                IllegalStateException.class,
                () -> registry.bindObserved(session, 1, "botone", expected, now));
        assertThrows(
                IllegalStateException.class,
                () -> registry.bindObserved(session, 2, "botone", expected, now.plusSeconds(1)));
    }

    @Test
    void revokedSessionCannotBeReusedAndNamesCanReceiveAFreshLease() {
        UUID session = UUID.randomUUID();
        UUID expected = UUID.randomUUID();
        TestIdentityRegistry registry = new TestIdentityRegistry();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        registry.registerAll(
                List.of(
                        new TestIdentityRegistry.Lease(
                                session, 1, "botone", expected, now.plusSeconds(60))),
                now,
                () -> {});
        registry.bindObserved(session, 1, "botone", expected, now);
        registry.revokeSession(session, 1);

        assertEquals(0, registry.size());
        assertThrows(
                IllegalStateException.class,
                () -> registry.bindObserved(session, 1, "botone", expected, now));
        UUID nextExpected = UUID.randomUUID();
        registry.registerAll(
                List.of(
                        new TestIdentityRegistry.Lease(
                                UUID.randomUUID(), 1, "BOTONE", nextExpected, now.plusSeconds(60))),
                now,
                () -> {});
        assertEquals(1, registry.size());
    }

    @Test
    void sameObservedUuidMayRetryAfterDisconnectBeforeAuthMe() {
        UUID session = UUID.randomUUID();
        UUID expected = UUID.randomUUID();
        TestIdentityRegistry registry = new TestIdentityRegistry();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        registry.registerAll(
                List.of(
                        new TestIdentityRegistry.Lease(
                                session, 1, "botone", expected, now.plusSeconds(60))),
                now,
                () -> {});

        registry.bindObserved(session, 1, "botone", expected, now);
        TestIdentityRegistry.BindingSnapshot retry =
                registry.bindObserved(session, 1, "botone", expected, now.plusSeconds(1));

        assertEquals(TestIdentityRegistry.BindingState.OBSERVED, retry.state());
        assertEquals(expected, retry.observedUuid());
    }

    @Test
    void renewalExtendsOnlyTheSameAuthenticatedIdentity() {
        UUID session = UUID.randomUUID();
        UUID expected = UUID.randomUUID();
        TestIdentityRegistry registry = new TestIdentityRegistry();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        registry.registerAll(
                List.of(
                        new TestIdentityRegistry.Lease(
                                session, 1, "botone", expected, now.plusSeconds(60))),
                now,
                () -> {});
        registry.bindObserved(session, 1, "botone", expected, now);
        registry.markAuthenticated(session, 1, "botone", expected, now);

        var until = now.plusSeconds(86_400);
        var first = new TestIdentityRegistry.Lease(session, 1, "botone", expected, until);
        registry.renewAll(List.of(first), now.plusSeconds(1), () -> {});
        var renewed = registry.snapshot("botone");
        assertEquals(TestIdentityRegistry.BindingState.AUTHENTICATED, renewed.state());
        assertEquals(until, renewed.expiresAt());
        var next =
                new TestIdentityRegistry.Lease(
                        session, 1, "botone", expected, until.plusSeconds(1));
        var invalid =
                new TestIdentityRegistry.Lease(session, 1, "botone", UUID.randomUUID(), until);
        assertThrows(
                IllegalStateException.class,
                () ->
                        registry.renewAll(
                                List.of(next, invalid),
                                now.plusSeconds(1),
                                () -> {
                                    throw new AssertionError();
                                }));
        assertEquals(renewed, registry.snapshot("botone"));
        assertThrows(
                IllegalStateException.class,
                () ->
                        registry.renewAll(
                                List.of(next),
                                now.plusSeconds(1),
                                () -> {
                                    throw new IllegalStateException();
                                }));
        assertEquals(renewed, registry.snapshot("botone"));
    }

    @Test
    void duplicateProfilesAndFailedReservationsDoNotPublishAPartialRoster() {
        var registry = new TestIdentityRegistry();
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        var first =
                new TestIdentityRegistry.Lease(
                        id, 1, "one", UUID.randomUUID(), now.plusSeconds(60));
        var duplicate =
                new TestIdentityRegistry.Lease(
                        id, 1, "two", first.expectedProfileUuid(), first.expiresAt());
        assertThrows(
                IllegalStateException.class,
                () ->
                        registry.registerAll(
                                List.of(first, duplicate),
                                now,
                                () -> {
                                    throw new AssertionError();
                                }));
        assertEquals(0, registry.size());
        assertThrows(
                IllegalStateException.class,
                () ->
                        registry.registerAll(
                                List.of(first),
                                now,
                                () -> {
                                    throw new IllegalStateException();
                                }));
        assertEquals(0, registry.size());
    }
}

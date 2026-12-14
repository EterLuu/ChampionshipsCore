package ink.ziip.championshipscore.core.test.auth;

import ink.ziip.championshipscore.core.test.TestIdentityRegistry;
import ink.ziip.championshipscore.core.test.TestSession;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure Core-side boundary between server pre-login observations and AuthMe authentication.
 *
 * <p>It does not perform network calls and never accepts a UUID as an authority from the Bot.
 */
public final class TestAuthGateway {
    public enum PreLoginStatus {
        NOT_TEST_IDENTITY,
        ACCEPTED,
        REJECTED
    }

    public record PreLoginResult(
            PreLoginStatus status, TestIdentityRegistry.BindingSnapshot binding, String reason) {
        public boolean accepted() {
            return status == PreLoginStatus.ACCEPTED;
        }
    }

    private final TestSession session;

    public TestAuthGateway(TestSession session) {
        this.session = Objects.requireNonNull(session, "session");
    }

    /** Observes Paper/AuthBridge's actual UUID before AuthMe's LoginEvent. */
    public synchronized PreLoginResult observePreLogin(
            String username, UUID serverObservedUuid, Instant now) {
        TestIdentityRegistry.BindingSnapshot existing = session.identities().snapshot(username);
        if (existing == null)
            return new PreLoginResult(PreLoginStatus.NOT_TEST_IDENTITY, null, "no test lease");
        if (session.state().terminal())
            return new PreLoginResult(
                    PreLoginStatus.REJECTED, existing, "test session is terminal");
        try {
            TestIdentityRegistry.BindingSnapshot binding =
                    session.identities()
                            .bindObserved(
                                    session.sessionId(),
                                    session.generation(),
                                    username,
                                    serverObservedUuid,
                                    now);
            return new PreLoginResult(PreLoginStatus.ACCEPTED, binding, "observed");
        } catch (RuntimeException failure) {
            return new PreLoginResult(PreLoginStatus.REJECTED, existing, failure.getMessage());
        }
    }

    /** Only the exact observation from this connection can authorize admission. */
    public TestIdentityRegistry.BindingSnapshot markAuthMeLogin(
            TestIdentityRegistry.BindingSnapshot binding, Instant now) {
        if (binding == null
                || !session.sessionId().equals(binding.sessionId())
                || !session.isCurrent(binding.generation()))
            throw new IllegalStateException("test session changed");
        return session.identities().markAuthenticated(binding, now);
    }
}

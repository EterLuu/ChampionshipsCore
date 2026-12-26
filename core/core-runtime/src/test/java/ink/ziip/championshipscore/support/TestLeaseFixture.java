package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.auth.SignedRequests;
import ink.ziip.championshipscore.auth.TestLeaseToken;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.test.TestSessionManager;

import java.time.Instant;
import java.util.UUID;

/**
 * Uses the production signed admission path. Fixtures restore config with
 * ConfigurationStateExtension.
 */
public final class TestLeaseFixture {
    private TestLeaseFixture() {}

    public static void grant(
            TestSessionManager manager,
            String username,
            UUID profile,
            Instant expires,
            Instant now) {
        if (!SignedRequests.validSecret(CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET))
            CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET = UUID.randomUUID().toString();
        var session = manager.activeSession();
        var claim =
                new TestLeaseToken.Claims(
                        "cc-core",
                        session.sessionId(),
                        session.generation(),
                        username,
                        profile,
                        expires.getEpochSecond(),
                        UUID.randomUUID().toString());
        manager.registerSignedLease(
                TestLeaseToken.sign(
                        claim,
                        TestLeaseToken.deriveSecretFromCoreSecret(
                                CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET)),
                now);
    }
}

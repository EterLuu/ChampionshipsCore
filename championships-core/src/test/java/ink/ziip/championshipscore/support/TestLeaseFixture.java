package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.api.test.TestSessionManager;
import ink.ziip.championshipscore.auth.TestLeaseToken;
import ink.ziip.championshipscore.configuration.config.CCConfig;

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
        if (CCConfig.TEST_AUTH_SERVER_ID == null || CCConfig.TEST_AUTH_SERVER_ID.isBlank())
            CCConfig.TEST_AUTH_SERVER_ID = "test-core";
        if (CCConfig.TEST_AUTH_HMAC_SECRET == null || CCConfig.TEST_AUTH_HMAC_SECRET.isBlank())
            CCConfig.TEST_AUTH_HMAC_SECRET = UUID.randomUUID().toString();
        var session = manager.activeSession();
        var claim =
                new TestLeaseToken.Claims(
                        CCConfig.TEST_AUTH_SERVER_ID,
                        session.sessionId(),
                        session.generation(),
                        username,
                        profile,
                        expires.getEpochSecond(),
                        UUID.randomUUID().toString());
        manager.registerSignedLease(
                TestLeaseToken.sign(claim, CCConfig.TEST_AUTH_HMAC_SECRET), now);
    }
}

package ink.ziip.championshipscore.core.test;

import ink.ziip.championshipscore.auth.SignedRequests;
import ink.ziip.championshipscore.auth.TestLeaseToken;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.test.TestIdentityRegistry.Lease;
import ink.ziip.championshipscore.core.test.auth.TestBotIdentityClient;
import ink.ziip.championshipscore.core.test.auth.TestIdentityReservations;
import ink.ziip.championshipscore.core.test.auth.TestLeaseNonceStore;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;

/** Applies a complete signed response under the session owner's lock. */
record TestLeaseAdmission(
        TestIdentityReservations reservations,
        BiPredicate<String, UUID> formalIdentityConflict,
        TestLeaseNonceStore nonces) {
    private void register(
            TestSession session,
            List<Lease> leases,
            List<String> nonceBatch,
            Instant now,
            boolean signedExtra) {
        var available = Set.copyOf(session.roster().botUsernames());
        var profiles = new HashMap<String, UUID>();
        for (Lease lease : leases) {
            if (!signedExtra && !available.contains(lease.username()))
                throw new IllegalArgumentException(
                        "username is not a current Bot seat: " + lease.username());
            if (formalIdentityConflict.test(lease.username(), lease.expectedProfileUuid()))
                throw new IllegalArgumentException(
                        "test identity conflicts with a formal Core identity: " + lease.username());
            profiles.put(lease.username(), lease.expectedProfileUuid());
        }
        session.identities()
                .registerAll(
                        leases,
                        now,
                        () -> {
                            nonces.consumeAll(nonceBatch);
                            if (session.mode() == TestSessionMode.OBSERVE)
                                reservations.reserveObserved(profiles);
                            else reservations.reserveAll(profiles);
                        });
    }

    void registerSigned(TestSession session, String token, Instant now) {
        var claim = verify(session, token, now, verificationSecret());
        boolean extra =
                session.mode() == TestSessionMode.OBSERVE
                        && !session.roster().botUsernames().contains(claim.username());
        if (extra
                && (!session.roster().observationOnly()
                        || !claim.username().matches("[a-z0-9_]{3,16}")))
            throw new IllegalArgumentException("invalid observation name");
        register(session, List.of(lease(claim)), List.of(claim.nonce()), now, extra);
        if (extra) {
            session.roster().addObserver(claim.username());
            session.resumeAuthentication();
        }
    }

    void applyWeb(
            TestSession session,
            List<TestBotIdentityClient.Lease> response,
            Instant now,
            boolean renewal) {
        String secret = verificationSecret();
        var claims =
                response.stream()
                        .map(
                                row -> {
                                    var claim = verify(session, row.token(), now, secret);
                                    if (!claim.username().equalsIgnoreCase(row.username()))
                                        throw new IllegalArgumentException(
                                                "Bot identity does not match the signed lease");
                                    return claim;
                                })
                        .toList();
        var leases = claims.stream().map(TestLeaseAdmission::lease).toList();
        var nonceBatch = claims.stream().map(TestLeaseToken.Claims::nonce).toList();
        if (renewal)
            session.identities().renewAll(leases, now, () -> nonces.consumeAll(nonceBatch));
        else register(session, leases, nonceBatch, now, false);
    }

    private static Lease lease(TestLeaseToken.Claims claim) {
        return new Lease(
                claim.sessionId(),
                claim.generation(),
                claim.username(),
                claim.profileUuid(),
                Instant.ofEpochSecond(claim.expiresAtEpochSecond()));
    }

    private static String verificationSecret() {
        String coreSecret = CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET;
        if (!SignedRequests.validSecret(coreSecret))
            throw new IllegalStateException("A valid CORE secret is required for test leases");
        return TestLeaseToken.deriveSecretFromCoreSecret(coreSecret);
    }

    private static TestLeaseToken.Claims verify(
            TestSession session, String token, Instant now, String secret) {
        return TestLeaseToken.verify(
                token,
                secret,
                CCConfig.CORE_ID,
                session.sessionId(),
                session.generation(),
                now.getEpochSecond());
    }
}

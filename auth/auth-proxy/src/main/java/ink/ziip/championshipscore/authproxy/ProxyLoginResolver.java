package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.auth.BotLoginPolicy;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/** Resolves live admission first and uses durable state only for transient cc-web outages. */
final class ProxyLoginResolver {
    private final ProxyIdentityClient client;
    private final ProxyAccessState state;
    private final boolean cacheEnabled;
    private final Duration maxStale;
    private final Logger logger;
    private final AtomicLong lastFallbackLogAt = new AtomicLong();
    private final BotLoginPolicy botPolicy;

    ProxyLoginResolver(
            ProxyIdentityClient client,
            ProxyAccessState state,
            boolean cacheEnabled,
            Duration maxStale,
            Logger logger) {
        this(
                client,
                state,
                cacheEnabled,
                maxStale,
                logger,
                BotLoginPolicy.of("autobot", java.util.List.of()));
    }

    ProxyLoginResolver(
            ProxyIdentityClient client,
            ProxyAccessState state,
            boolean cacheEnabled,
            Duration maxStale,
            Logger logger,
            BotLoginPolicy botPolicy) {
        this.botPolicy = botPolicy;
        if (maxStale.isNegative())
            throw new IllegalArgumentException("Offline cache maximum age must not be negative");
        this.client = client;
        this.state = state;
        this.cacheEnabled = cacheEnabled;
        this.maxStale = maxStale;
        this.logger = logger;
    }

    ProxyIdentityClient.LoginProfile lookup(String username) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            var started = state.generation(username);
            ProxyIdentityClient.LoginProfile live;
            try {
                live = client.lookup(username);
            } catch (Exception failure) {
                return fallback(username, failure);
            }
            if (state.acceptLookup(username, started, live, cacheEnabled)) return live;

            // A newer denial is definitive. A rename or new grant needs a fresh live lookup.
            var current = state.cachedProfile(username, Duration.ZERO, Instant.now());
            if (current != null && !"ALLOWED".equals(current.status)) return current;
        }
        throw new IllegalStateException("Admission state changed during login");
    }

    ProxyIdentityClient.LoginProfile fallback(String username, Exception failure) throws Exception {
        if (!cacheEnabled || !ProxyIdentityClient.isServiceUnavailable(failure)) throw failure;
        var cached = state.offlineProfile(username, maxStale, botPolicy);
        if (cached == null) throw failure;
        logFallback();
        return cached;
    }

    private void logFallback() {
        if (claimLogWindow(lastFallbackLogAt)) {
            logger.warning("cc-web is unavailable; using the persisted auth proxy login cache");
        }
    }

    private static boolean claimLogWindow(AtomicLong lastLogAt) {
        long now = System.currentTimeMillis();
        while (true) {
            long previous = lastLogAt.get();
            if (now - previous < 60_000L) return false;
            if (lastLogAt.compareAndSet(previous, now)) return true;
        }
    }
}

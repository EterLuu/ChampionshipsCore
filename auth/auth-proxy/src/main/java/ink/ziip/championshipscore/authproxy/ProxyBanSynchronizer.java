package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.auth.AuthSyncLoop.Outcome;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Keeps Bungee responsible for disconnecting already connected denied players. */
final class ProxyBanSynchronizer implements Runnable {
    @FunctionalInterface
    interface BanKick {
        void kick(String username, String reason, String expiresAt);
    }

    private final ProxyIdentityClient client;
    private final ProxyAccessState state;
    private final BanKick kickBannedPlayer;
    private final BiConsumer<String, Boolean> kickRevokedPlayer;
    private final Logger logger;
    private final AtomicBoolean running = new AtomicBoolean();
    private int consecutiveFailures;
    private long lastUnavailableLogAt;

    ProxyBanSynchronizer(
            ProxyIdentityClient client,
            ProxyAccessState state,
            BanKick kickBannedPlayer,
            BiConsumer<String, Boolean> kickRevokedPlayer,
            Logger logger) {
        this.client = client;
        this.state = state;
        this.kickBannedPlayer = kickBannedPlayer;
        this.kickRevokedPlayer = kickRevokedPlayer;
        this.logger = logger;
    }

    @Override
    public void run() {
        syncOnce(Duration.ZERO);
    }

    Outcome syncOnce(Duration waitDuration) {
        if (!running.compareAndSet(false, true)) return Outcome.PAUSED;
        try {
            Outcome outcome;
            if (!state.initialized()) {
                bootstrap();
                outcome = Outcome.DRAIN;
            } else outcome = applyChanges(waitDuration);
            consecutiveFailures = 0;
            return outcome;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Outcome.PAUSED;
        } catch (Exception exception) {
            logFailure(exception);
            return Outcome.FAILED;
        } finally {
            running.set(false);
        }
    }

    private void logFailure(Exception failure) {
        consecutiveFailures++;
        if (!ProxyIdentityClient.isServiceUnavailable(failure)) {
            logger.log(Level.WARNING, "Could not synchronize proxy ban state", failure);
            return;
        }
        long now = System.currentTimeMillis();
        if (consecutiveFailures == 1 || now - lastUnavailableLogAt >= 60_000L) {
            lastUnavailableLogAt = now;
            logger.warning(
                    "Auth proxy web service unavailable; retrying (attempt "
                            + consecutiveFailures
                            + ")");
        }
    }

    private void bootstrap() throws Exception {
        ProxyIdentityClient.ProxyBanSnapshot snapshot = client.banSnapshot();
        if (snapshot == null || snapshot.maintenance == null || snapshot.bans == null) {
            throw new IllegalStateException("Bridge proxy access snapshot is incomplete");
        }
        state.replaceSnapshot(snapshot, Instant.now());
        for (ProxyIdentityClient.ProxyBan ban : snapshot.bans) {
            if (ban == null || !isActive(ban.expiresAt)) continue;
            kick(requireUsername(ban.username), ban.reason, ban.expiresAt);
        }
    }

    private Outcome applyChanges(Duration waitDuration) throws Exception {
        String cursor = state.cursor();
        ProxyIdentityClient.ProxyChangeBatch batch;
        try {
            batch = client.changesAfter(cursor, waitDuration);
        } catch (ProxyIdentityClient.BridgeHttpException exception) {
            if (!exception.rejectsCursor()) throw exception;
            resynchronize(cursor, exception);
            return Outcome.DRAIN;
        }
        if (batch == null || batch.maintenance == null || batch.changes == null) {
            throw new IllegalStateException("Bridge proxy change batch is incomplete");
        }
        state.applyChanges(batch, Instant.now());
        for (ProxyIdentityClient.ProxyChange change : batch.changes) {
            if (change == null || !isMinecraftUsername(change.authmeUsername)) continue;
            String status = change.status == null ? change.operation : change.status;
            if ("BANNED".equals(status) && isActive(change.expiresAt)) {
                kick(change.authmeUsername, change.reason, change.expiresAt);
            } else if ("REVOKED".equals(status) || "UNBOUND".equals(status)) {
                kickRevokedPlayer.accept(change.authmeUsername, Boolean.TRUE.equals(change.bot));
            }
        }
        return batch.changes.isEmpty() ? Outcome.CAUGHT_UP : Outcome.DRAIN;
    }

    /**
     * Waiting for cc-web to catch up with a rejected cursor would skip every event whose id is
     * reissued after a database restore, so the cache is rebuilt from a fresh snapshot. If that
     * request fails, the state stays uninitialized and the next run bootstraps.
     */
    private void resynchronize(String cursor, ProxyIdentityClient.BridgeHttpException rejection)
            throws Exception {
        logger.warning(
                "cc-web rejected proxy event cursor "
                        + cursor
                        + " ("
                        + rejection.getMessage()
                        + "); reloading the full access snapshot");
        state.requireSnapshot();
        bootstrap();
        logger.info("Reloaded the proxy access snapshot at event cursor " + state.cursor());
    }

    private void kick(String username, String reason, String expiresAt) {
        kickBannedPlayer.kick(username, reason == null ? "" : reason, expiresAt);
    }

    private static boolean isActive(String expiresAt) {
        if (expiresAt == null || expiresAt.isBlank()) return true;
        try {
            return Instant.parse(expiresAt).isAfter(Instant.now());
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static String requireUsername(String username) {
        if (!isMinecraftUsername(username)) {
            throw new IllegalArgumentException("Invalid Minecraft username in bridge response");
        }
        return username;
    }

    private static boolean isMinecraftUsername(String username) {
        return username != null && username.matches("^[A-Za-z0-9_]{3,16}$");
    }
}

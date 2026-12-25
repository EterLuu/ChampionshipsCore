package ink.ziip.championshipscore.authbridge.bridge;

import ink.ziip.championshipscore.auth.AuthAdmissionOwner;
import ink.ziip.championshipscore.auth.AuthIdentity;
import ink.ziip.championshipscore.auth.AuthSyncLoop.Outcome;
import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.auth.SignedRequests;
import ink.ziip.championshipscore.authbridge.BridgeText;
import ink.ziip.championshipscore.authbridge.authme.AuthMeHashStore;
import ink.ziip.championshipscore.authbridge.model.BridgeChange;
import ink.ziip.championshipscore.authbridge.model.BridgeChangeBatch;
import ink.ziip.championshipscore.authbridge.model.BridgeControlJob;
import ink.ziip.championshipscore.authbridge.model.BridgeControlPlayer;
import ink.ziip.championshipscore.authbridge.model.BridgeSnapshot;
import ink.ziip.championshipscore.authbridge.model.BridgeSnapshotBan;
import ink.ziip.championshipscore.authbridge.model.BridgeSnapshotPlayer;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.shared.presentation.ThemeRenderer;
import ink.ziip.championshipscore.spi.player.event.PlayerNameChangeEvent;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Synchronizes website access state. Authlib supplies login UUIDs; this class verifies and migrates
 * them.
 */
public final class BridgeSynchronizer implements Runnable {
    private final Plugin plugin;
    private final BridgeApiClient client;
    private final AuthMeHashStore authMe;
    private final LocalAccessState state;
    private final BridgeUuidResolver uuidResolver;
    private final BridgeControlOperations controls;
    private final String usernameUpdatedMessage;
    private final String accessRevokedMessage;
    private final BanPresentation banPresentation;
    private final AuthAdmissionOwner admissionOwner;
    private final AtomicBoolean running = new AtomicBoolean();
    private LocalAccessState.ControlCompletion unstaged;
    private final Set<String> replayRemovals = new LinkedHashSet<>();
    private int consecutiveFailures;
    private long lastUnavailableLogAt;

    public BridgeSynchronizer(
            Plugin plugin,
            BridgeApiClient client,
            AuthMeHashStore authMe,
            LocalAccessState state,
            String usernameUpdatedMessage,
            String accessRevokedMessage,
            BridgeUuidResolver uuidResolver,
            AuthAdmissionOwner admissionOwner,
            BanPresentation banPresentation) {
        this.plugin = plugin;
        this.client = client;
        this.authMe = authMe;
        this.state = state;
        this.uuidResolver = uuidResolver;
        controls = new BridgeControlOperations(authMe, state, uuidResolver);
        this.usernameUpdatedMessage = usernameUpdatedMessage;
        this.accessRevokedMessage = accessRevokedMessage;
        this.admissionOwner = admissionOwner;
        this.banPresentation = java.util.Objects.requireNonNull(banPresentation, "banPresentation");
    }

    @Override
    public void run() {
        syncOnce(Duration.ZERO);
    }

    public Outcome syncOnce(Duration waitDuration) {
        if (!running.compareAndSet(false, true)) return Outcome.PAUSED;
        try {
            boolean pending =
                    !state.bindingSnapshotApplied()
                            || !state.synchronizedOnce()
                            || state.resynchronizing()
                            || state.pendingAcknowledgement() != null
                            || state.pendingControlCompletion() != null
                            || state.maintenanceInProgress();
            applyBindingSnapshotIfNeeded();
            retryPendingAcknowledgement();
            retryPendingControlCompletion();
            Outcome control = processControlJob();
            if (control == Outcome.PAUSED || control == Outcome.FAILED) return control;

            BridgeChangeBatch batch =
                    client.changesAfter(
                            state.cursor(),
                            pending || control == Outcome.DRAIN ? Duration.ZERO : waitDuration);
            validateBatch(batch);
            String lastAppliedId = null;
            try {
                for (BridgeChange change : batch.changes()) {
                    if (change == null)
                        throw new IllegalStateException(
                                "Bridge API response contains a null change");
                    String id = change.id() == null ? null : SignedRequests.cursor(change.id());
                    apply(change);
                    if (id != null) lastAppliedId = id;
                }
            } catch (RuntimeException failure) {
                if (lastAppliedId != null) {
                    try {
                        state.advance(lastAppliedId);
                    } catch (IOException checkpointFailure) {
                        failure.addSuppressed(checkpointFailure);
                    }
                }
                throw failure;
            }
            state.advance(batch.nextCursor());
            client.acknowledge(batch.nextCursor());
            state.confirmAcknowledged(batch.nextCursor());
            if (state.resynchronizing()
                    && batch.changes().size() < BridgeApiClient.CHANGE_PAGE_SIZE) {
                state.finishResynchronization();
                reconcileOnlinePlayers();
                plugin.getLogger()
                        .info(
                                "Auth bridge resynchronization finished at outbox cursor "
                                        + batch.nextCursor()
                                        + ".");
            }
            consecutiveFailures = 0;
            return batch.changes().size() >= BridgeApiClient.CHANGE_PAGE_SIZE
                    ? Outcome.DRAIN
                    : Outcome.CAUGHT_UP;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Outcome.PAUSED;
        } catch (Exception exception) {
            if (resynchronizeAfterRejectedCursor(exception)) return Outcome.DRAIN;
            logFailure(exception);
            return Outcome.FAILED;
        } finally {
            running.set(false);
        }
    }

    /**
     * cc-web refuses a cursor beyond every outbox id it has issued, which happens after its
     * database is restored from an older backup. Retrying the same acknowledgment can never
     * succeed, so start over like a fresh install: import the snapshot, then replay the outbox.
     */
    private boolean resynchronizeAfterRejectedCursor(Exception failure) throws RuntimeException {
        if (!(failure instanceof BridgeApiException api) || !api.rejectsCursor()) return false;
        // A cursor of 0 is always valid; refusing it is a server fault, not stale local state.
        if ("0".equals(state.cursor()) && state.pendingAcknowledgement() == null) return false;
        try {
            String rejected = state.cursor();
            state.beginResynchronization();
            replayRemovals.clear();
            consecutiveFailures = 0;
            plugin.getLogger()
                    .warning(
                            "cc-web rejected auth bridge cursor "
                                    + rejected
                                    + " ("
                                    + api.code()
                                    + "); re-importing the website snapshot and replaying its"
                                    + " outbox from the start.");
            return true;
        } catch (IOException saveFailure) {
            failure.addSuppressed(saveFailure);
            return false;
        }
    }

    /**
     * Imports accounts that were bound before the bridge began emitting PROVISION events. This is
     * intentionally one-shot and is persisted only after every account has been applied
     * successfully.
     */
    private void applyBindingSnapshotIfNeeded() throws Exception {
        if (state.bindingSnapshotApplied()) return;
        BridgeSnapshot snapshot = client.snapshot();
        if (snapshot == null || snapshot.players() == null) {
            throw new IllegalStateException("Bridge snapshot is incomplete");
        }
        for (BridgeSnapshotPlayer player : snapshot.players()) {
            String username = requireUsername(player.username());
            String accountId = LocalAccessState.canonicalAccount(player.accountId());
            UUID uuid = resolveUuid(username, player.uuidSource(), player.minecraftUuid());
            authMe.provision(username, requirePasswordHash(player.passwordHash()), uuid);
            state.recordIdentity(
                    username,
                    accountId,
                    uuid.toString(),
                    Boolean.TRUE.equals(player.bot()),
                    player.allowedCidrs());
            state.setAuthVersion(username, player.version());
        }
        if (state.resynchronizing()) adoptSnapshotAccess(snapshot);
        state.markBindingSnapshotApplied();
        plugin.getLogger()
                .info(
                        "Imported "
                                + snapshot.players().size()
                                + " bound account(s) into AuthMe from the bridge snapshot.");
    }

    /**
     * During resynchronization the snapshot is the website's current truth. Identities and bans
     * that only exist locally (created after the backup the website was restored from) would never
     * be revoked by the replay, so they are dropped here.
     */
    private void adoptSnapshotAccess(BridgeSnapshot snapshot) throws IOException {
        Set<String> admitted = new LinkedHashSet<>();
        for (BridgeSnapshotPlayer player : snapshot.players()) admitted.add(player.username());
        state.retainIdentities(admitted);
        if (snapshot.bans() == null) return; // Older cc-web: the outbox replay restores bans.
        Map<String, LocalAccessState.Ban> bans = new LinkedHashMap<>();
        for (BridgeSnapshotBan ban : snapshot.bans()) {
            bans.put(
                    requireUsername(ban.username()),
                    new LocalAccessState.Ban(
                            ban.reason() == null ? "" : ban.reason(),
                            ban.expiresAt() == null || ban.expiresAt().isBlank()
                                    ? null
                                    : ban.expiresAt()));
        }
        state.replaceBans(bans);
    }

    private void logFailure(Exception failure) {
        consecutiveFailures++;
        if (!isWebUnavailable(failure)) {
            plugin.getLogger().log(Level.WARNING, "Auth bridge synchronization failed", failure);
            return;
        }
        long now = System.currentTimeMillis();
        if (consecutiveFailures == 1 || now - lastUnavailableLogAt >= 60_000L) {
            lastUnavailableLogAt = now;
            plugin.getLogger()
                    .warning(
                            "Auth bridge web service unavailable; retrying (attempt "
                                    + consecutiveFailures
                                    + ")");
        }
    }

    private static boolean isWebUnavailable(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof BridgeApiException api
                    && (api.status() == 429 || api.status() >= 500)) return true;
            if (current instanceof ConnectException
                    || current instanceof HttpTimeoutException
                    || current instanceof java.net.UnknownHostException
                    || current instanceof IOException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private void retryPendingAcknowledgement() throws Exception {
        LocalAccessState.PendingAcknowledgement pending = state.pendingAcknowledgement();
        if (pending == null) return;
        client.acknowledge(pending.cursor());
        state.confirmAcknowledged(pending.cursor());
    }

    private void retryPendingControlCompletion() throws Exception {
        if (unstaged != null) {
            state.stageControlCompletion(unstaged.jobId(), unstaged.result());
            unstaged = null;
        }
        LocalAccessState.ControlCompletion pending = state.pendingControlCompletion();
        if (pending == null) return;
        client.completeControlJob(pending.jobId(), true, pending.result(), null);
        state.finishControlCompletion(pending.jobId());
    }

    private static void validateBatch(BridgeChangeBatch batch) {
        if (batch == null) throw new IllegalStateException("Bridge API returned an empty response");
        if (batch.changes() == null)
            throw new IllegalStateException("Bridge API response is missing changes");
        if (batch.nextCursor() == null || batch.nextCursor().isBlank()) {
            throw new IllegalStateException("Bridge API response is missing nextCursor");
        }
        SignedRequests.cursor(batch.nextCursor());
    }

    void apply(BridgeChange change) {
        String username = requireUsername(change.authmeUsername());
        String accountId = LocalAccessState.canonicalAccount(change.accountId());
        String operation = change.operation();
        if (operation == null || operation.isBlank()) {
            throw new IllegalArgumentException(
                    "Bridge change is missing operation (id=" + change.id() + ")");
        }
        boolean requiresUuid =
                Set.of("PROVISION", "PASSWORD_UPDATED", "USERNAME_UPDATED", "WHITELISTED")
                        .contains(operation);
        UUID uuid =
                requiresUuid
                        ? resolveUuid(username, change.uuidSource(), change.minecraftUuid())
                        : null;
        switch (operation) {
            case "PROVISION", "PASSWORD_UPDATED" -> {
                int previous = state.authVersion(username, accountId);
                if (change.version() < previous) return;
                if ("PROVISION".equals(operation)) {
                    if (change.version() > previous || !authMe.hasAccount(username))
                        authMe.provision(username, change.passwordHash(), requireUuid(uuid));
                } else if (change.version() > previous) {
                    authMe.updatePassword(username, change.passwordHash());
                }
                state.recordIdentity(
                        username,
                        accountId,
                        requireUuid(uuid).toString(),
                        Boolean.TRUE.equals(change.bot()),
                        change.allowedCidrs());
                state.setAuthVersion(username, change.version());
            }
            case "USERNAME_UPDATED" -> {
                String oldUsername = requireUsername(change.oldAuthmeUsername());
                authMe.rename(oldUsername, username, requireUuid(uuid));
                notifyCoreNameChange(oldUsername, username, uuid);
                state.rename(oldUsername, username, accountId, uuid.toString());
                if (state.resynchronizing())
                    replayRemovals.add(AuthIdentity.normalizeUsername(oldUsername));
                kick(
                        oldUsername,
                        replacePlaceholders(usernameUpdatedMessage, oldUsername, username));
            }
            case "WHITELISTED" ->
                    state.recordIdentity(
                            username,
                            accountId,
                            uuid.toString(),
                            Boolean.TRUE.equals(change.bot()),
                            change.allowedCidrs());
            case "REVOKED" -> {
                authMe.remove(username);
                state.revoke(username);
                if (state.resynchronizing() && Boolean.TRUE.equals(change.bot()))
                    replayRemovals.add(AuthIdentity.normalizeUsername(username));
                if (admissionOwner == AuthAdmissionOwner.BRIDGE
                        || Boolean.TRUE.equals(change.bot())) kick(username, accessRevokedMessage);
            }
            case "BANNED" -> {
                try {
                    state.ban(username, change.reason(), change.expiresAt());
                } catch (IOException failure) {
                    throw new IllegalStateException("Unable to save local ban state", failure);
                }
                if (admissionOwner == AuthAdmissionOwner.BRIDGE) {
                    kick(username, banPresentation.render(change.reason(), change.expiresAt()));
                }
            }
            case "UNBANNED" -> {
                try {
                    state.unban(username);
                } catch (IOException failure) {
                    throw new IllegalStateException("Unable to save local ban state", failure);
                }
            }
            default -> throw new IllegalArgumentException("Unknown bridge operation: " + operation);
        }
    }

    /** cc-web chooses the source; Bridge only executes that explicit source. */
    private UUID resolveUuid(String username, String source, String suppliedUuid) {
        return uuidResolver.resolve(username, source, suppliedUuid);
    }

    private Outcome processControlJob() throws Exception {
        var envelope = client.controlJob();
        if (envelope == null || envelope.job() == null) {
            return state.maintenanceInProgress() ? Outcome.PAUSED : Outcome.CAUGHT_UP;
        }
        BridgeControlJob job = envelope.job();
        AuthIdentity.parseUuid(job.id(), "control job id");
        state.beginMaintenance(job.id());
        if (!serverIsEmpty()) return Outcome.PAUSED;
        boolean identityMigration = "IDENTITY_MODE_MIGRATION".equals(job.operation());
        Map<String, Object> result;
        try {
            result = controls.execute(job);
        } catch (Exception failure) {
            if (Thread.currentThread().isInterrupted() || failure instanceof InterruptedException)
                throw failure;
            try {
                client.completeControlJob(
                        job.id(),
                        false,
                        null,
                        failure.getClass().getSimpleName()
                                + ": "
                                + String.valueOf(failure.getMessage()));
            } catch (Exception completionFailure) {
                failure.addSuppressed(completionFailure);
            }
            if (!identityMigration) {
                try {
                    state.clearMaintenance(job.id());
                } catch (Exception stateFailure) {
                    failure.addSuppressed(stateFailure);
                }
            }
            plugin.getLogger()
                    .log(Level.WARNING, "Bridge control job failed: " + job.id(), failure);
            return Outcome.FAILED;
        }
        unstaged = new LocalAccessState.ControlCompletion(job.id(), Map.copyOf(result));
        // A lost success response leaves the staged completion for retry. Never report
        // the already-applied operation as failed just because its HTTP reply was lost.
        retryPendingControlCompletion();
        return Outcome.DRAIN;
    }

    RemoveUnknownAllowlist parseRemoveUnknownAllowlist(List<BridgeControlPlayer> players) {
        return controls.parseRemoveUnknownAllowlist(players);
    }

    record RemoveUnknownAllowlist(Set<String> usernames, Set<UUID> uuids) {
        RemoveUnknownAllowlist {
            usernames = Set.copyOf(usernames);
            uuids = Set.copyOf(uuids);
        }
    }

    private boolean serverIsEmpty() throws Exception {
        if (state.hasPendingLogins()) return false;
        var server = plugin.getServer();
        return server.getScheduler()
                .callSyncMethod(
                        plugin,
                        () -> server.getOnlinePlayers().isEmpty() && !state.hasPendingLogins())
                .get(10, TimeUnit.SECONDS);
    }

    private void reconcileOnlinePlayers() {
        var server = plugin.getServer();
        if (server == null) return;
        Set<String> revoked = Set.copyOf(replayRemovals);
        replayRemovals.clear();
        server.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (state.resynchronizing()) return;
                            for (var player : List.copyOf(server.getOnlinePlayers())) {
                                String reason =
                                        replayDenial(
                                                player.getName(), player.getUniqueId(), revoked);
                                if (reason != null) player.kick(BridgeText.component(reason));
                            }
                        });
    }

    private String replayDenial(String username, UUID uuid, Set<String> revoked) {
        if (state.corrupted(username)) return accessRevokedMessage;
        if (admissionOwner == AuthAdmissionOwner.BRIDGE) {
            var ban = state.activeBan(username, java.time.Instant.now());
            if (ban != null) return banPresentation.render(ban.reason(), ban.expiresAt());
        }
        UUID expected = state.expectedUuid(username);
        if (expected != null) return expected.equals(uuid) ? null : accessRevokedMessage;
        if (admissionOwner == AuthAdmissionOwner.BRIDGE
                || revoked.contains(AuthIdentity.normalizeUsername(username)))
            return accessRevokedMessage;
        return null;
    }

    private void kick(String username, String reason) {
        // Replayed history must not disconnect players whose current access is unchanged.
        if (state.resynchronizing()) return;
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            var player = Bukkit.getPlayerExact(username);
                            if (player != null) {
                                player.kick(
                                        BridgeText.component(
                                                reason == null || reason.isBlank()
                                                        ? accessRevokedMessage
                                                        : reason));
                            }
                        });
    }

    private static String replacePlaceholders(
            String template, String oldUsername, String newUsername) {
        return MessageTemplate.render(
                template == null ? "" : template,
                java.util.Map.of(
                        "%old%", ThemeRenderer.literal(oldUsername == null ? "" : oldUsername),
                        "%new%", ThemeRenderer.literal(newUsername == null ? "" : newUsername)));
    }

    private void notifyCoreNameChange(
            String oldUsername, String newUsername, UUID replacementUuid) {
        PlayerNameChangeEvent event =
                new PlayerNameChangeEvent(oldUsername, newUsername, replacementUuid);
        Bukkit.getPluginManager().callEvent(event);
        if (!Boolean.TRUE.equals(awaitCore(event.completion(), "name migration")))
            throw new IllegalStateException("Core rejected name migration for " + oldUsername);
    }

    static <T> T awaitCore(java.util.concurrent.CompletableFuture<T> completion, String operation) {
        try {
            return completion.get(60, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while waiting for Core " + operation, exception);
        } catch (TimeoutException exception) {
            throw new IllegalStateException("Timed out waiting for Core " + operation, exception);
        } catch (java.util.concurrent.ExecutionException exception) {
            throw new IllegalStateException("Core " + operation + " failed", exception.getCause());
        }
    }

    private static String requireUsername(String username) {
        return AuthIdentity.requireUsername(username);
    }

    static String requirePasswordHash(String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Missing password hash");
        }
        return passwordHash;
    }

    private static UUID requireUuid(UUID uuid) {
        if (uuid == null)
            throw new IllegalStateException("Minecraft UUID is required for this bridge operation");
        return uuid;
    }
}

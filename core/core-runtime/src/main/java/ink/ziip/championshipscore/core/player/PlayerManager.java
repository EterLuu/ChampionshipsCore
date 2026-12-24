package ink.ziip.championshipscore.core.player;

import ink.ziip.championshipscore.auth.AuthIdentity;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.player.PlayerDao;
import ink.ziip.championshipscore.core.database.player.PlayerDaoImpl;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.player.entry.PlayerEntry;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.player.identity.PlayerUuidLookupException;
import ink.ziip.championshipscore.core.player.identity.PlayerUuidSource;
import ink.ziip.championshipscore.core.player.identity.ProfileUuidResolver;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.spi.player.entry.PlayerUnknownRemovalResult;
import ink.ziip.championshipscore.spi.player.entry.PlayerUuidMigration;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

public class PlayerManager extends BaseManager {
    private BukkitTask feedbackExpiry;
    private final Map<UUID, ChampionshipPlayer> cachedPlayers = new ConcurrentHashMap<>();
    private final Map<String, UUID> cachedPlayerUUID = new ConcurrentHashMap<>();
    private final Map<UUID, String> cachedPlayerName = new ConcurrentHashMap<>();
    private final Object[] identityLocks =
            java.util.stream.Stream.generate(Object::new).limit(64).toArray();
    private final Set<UUID> ephemeralTestIdentities = ConcurrentHashMap.newKeySet();
    private final PlayerDao playerDao;
    private volatile ProfileUuidResolver profileUuidResolver;
    private final PlayerUuidSource uuidSource;

    public PlayerManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        playerDao = new PlayerDaoImpl(championshipsCore);
        uuidSource = PlayerUuidSource.parse(CCConfig.IDENTITY_MODE);
        uuidSource.validateConfiguration(CCConfig.IDENTITY_PROFILE_API_BASE_URL);
    }

    @Override
    public void load() {
        feedbackExpiry =
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(plugin, CoreMessages::expireToasts, 2L, 2L);
        if (uuidSource == PlayerUuidSource.PROFILE_UUID)
            profileUuidResolver =
                    new ProfileUuidResolver(
                            Duration.ofSeconds(
                                    Math.max(1L, CCConfig.IDENTITY_CONNECT_TIMEOUT_SECONDS)),
                            Duration.ofSeconds(
                                    Math.max(1L, CCConfig.IDENTITY_REQUEST_TIMEOUT_SECONDS)));
        for (Player player : Bukkit.getOnlinePlayers()) {
            addPlayer(player);
            cacheIdentity(player.getName(), player.getUniqueId(), java.util.Set.of());
        }
    }

    @Override
    public void unload() {
        if (feedbackExpiry != null) feedbackExpiry.cancel();
        feedbackExpiry = null;
        CoreMessages.clearFeedback();
        var resolver = profileUuidResolver;
        profileUuidResolver = null;
        if (resolver != null) resolver.close();
        cachedPlayers.clear();
        cachedPlayerUUID.clear();
        cachedPlayerName.clear();
        ephemeralTestIdentities.clear();
    }

    public ChampionshipPlayer addPlayer(@NotNull UUID uuid) {
        return cachedPlayers.computeIfAbsent(
                uuid,
                id ->
                        new ChampionshipPlayer(
                                id, player -> plugin.getTeamManager().getTeamByPlayer(player)));
    }

    public void addPlayer(@NotNull Player player) {
        UUID uuid = player.getUniqueId();
        addPlayer(uuid);
    }

    /** Publish the identity verified during asynchronous pre-login. No database I/O on join. */
    public void acceptIdentity(@NotNull PlayerIdentityMigrationResult migration) {
        if (!migration.successful() || migration.currentUuid() == null)
            throw new IllegalArgumentException("Unverified player identity");
        String username = migration.username();
        UUID uuid = migration.currentUuid();
        cacheIdentity(username, uuid, migration.previousUuids());
        addPlayer(uuid);
        plugin.getTeamManager().applyIdentityMigration(migration);
        if (migration.successful() && migration.migratedPointRows() > 0) {
            plugin.getRankManager().refreshAfterPendingPointWrites();
        }
        if (migration.successful() && migration.changed()) {
            plugin.getRedisManager()
                    .publishDatabaseChange(
                            "player-identity-migrated",
                            DatabaseSyncDomain.PLAYER,
                            DatabaseSyncDomain.TEAM,
                            DatabaseSyncDomain.RANK);
        }
    }

    /**
     * Registers a test player only in the in-memory presentation/player cache. This method must be
     * called after the AuthMe confirmation boundary; it deliberately never touches PlayerDao,
     * formal teams, ranks, or Redis.
     */
    public void prepareEphemeralTestIdentity(@NotNull String username, @NotNull UUID uuid) {
        String normalizedName = normalizeName(username);
        // A test identity is deliberately ephemeral. Refuse to overwrite a formal/cache entry
        // because cacheIdentity() evicts the previous name/UUID pair and cannot reconstruct all
        // of the metadata that may have been attached to it after the test ends.
        if (!ephemeralTestIdentities.contains(uuid)) {
            UUID cachedUuid = cachedPlayerUUID.get(normalizedName);
            String cachedName = cachedPlayerName.get(uuid);
            if (cachedUuid != null && !cachedUuid.equals(uuid)) {
                throw new IllegalStateException(
                        "test identity username already belongs to another cached UUID: "
                                + username);
            }
            if (cachedName != null && !cachedName.equalsIgnoreCase(username)) {
                throw new IllegalStateException(
                        "test identity UUID already belongs to another cached username: " + uuid);
            }
            if (cachedPlayers.containsKey(uuid)) {
                throw new IllegalStateException(
                        "test identity UUID already belongs to a formal player: " + uuid);
            }
        } else {
            String previousTestName = cachedPlayerName.get(uuid);
            if (previousTestName != null && !previousTestName.equalsIgnoreCase(username))
                cachedPlayerUUID.remove(normalizeName(previousTestName), uuid);
        }
        ephemeralTestIdentities.add(uuid);
        cacheIdentity(username, uuid, java.util.Set.of());
        addPlayer(uuid);
    }

    /** Removes the in-memory identity created by {@link #prepareEphemeralTestIdentity}. */
    public void removeEphemeralTestIdentity(@NotNull UUID uuid) {
        if (!ephemeralTestIdentities.remove(uuid)) return;
        cachedPlayerName.remove(uuid);
        cachedPlayerUUID.entrySet().removeIf(entry -> uuid.equals(entry.getValue()));
        cachedPlayers.remove(uuid);
    }

    /**
     * Checks the durable and in-memory identity surfaces before a test lease is admitted. Database
     * failures are propagated so the caller can fail closed instead of reserving a production
     * identity while the database is unavailable.
     */
    public boolean conflictsWithFormalIdentity(@NotNull String username, @NotNull UUID uuid) {
        String normalizedName = normalizeName(username);
        Player onlineByName = Bukkit.getPlayerExact(username);
        if (onlineByName != null || Bukkit.getPlayer(uuid) != null) return true;
        UUID cachedUuid = cachedPlayerUUID.get(normalizedName);
        if (cachedUuid != null) return true;
        String cachedName = cachedPlayerName.get(uuid);
        if (cachedName != null) return true;
        return playerDao.hasIdentity(uuid, username);
    }

    /** Applies an approved name change before the player logs in again. */
    @NotNull
    public CompletionStage<PlayerIdentityMigrationResult> migrateApprovedName(
            @NotNull String oldName, @NotNull String newName, @Nullable UUID replacementUuid) {
        return plugin.getDatabaseManager()
                .query(
                        () -> {
                            long rosterEpoch = plugin.getTeamManager().rosterEpoch();
                            return playerDao
                                    .migrateNameChange(oldName, newName, replacementUuid)
                                    .withRosterEpoch(rosterEpoch);
                        })
                .thenApply(
                        migration -> {
                            if (!migration.successful()) return migration;
                            cacheIdentity(
                                    newName, migration.currentUuid(), migration.previousUuids());
                            Bukkit.getScheduler()
                                    .runTask(
                                            plugin,
                                            () -> {
                                                plugin.getTeamManager()
                                                        .applyIdentityMigration(migration);
                                                if (migration.migratedPointRows() > 0)
                                                    plugin.getRankManager()
                                                            .refreshAfterPendingPointWrites();
                                                plugin.getRedisManager()
                                                        .publishDatabaseChange(
                                                                "player-name-changed",
                                                                DatabaseSyncDomain.PLAYER,
                                                                DatabaseSyncDomain.TEAM,
                                                                DatabaseSyncDomain.RANK);
                                            });
                            return migration;
                        });
    }

    /** Rewrites all durable Core identities in one database transaction. */
    public CompletionStage<Integer> migrateIdentities(@NotNull List<PlayerUuidMigration> players) {
        return plugin.getDatabaseManager()
                .query(() -> playerDao.migrateIdentities(players))
                .thenCompose(
                        changed -> {
                            invalidateDatabaseIdentityCache();
                            return plugin.getTeamManager()
                                    .refreshFormalTeamsFromDatabase()
                                    .thenCompose(
                                            ignored -> {
                                                CompletableFuture<Integer> completed =
                                                        new CompletableFuture<>();
                                                Bukkit.getScheduler()
                                                        .runTask(
                                                                plugin,
                                                                () -> {
                                                                    try {
                                                                        plugin.getRankManager()
                                                                                .refreshAfterPendingPointWrites();
                                                                        plugin.getRedisManager()
                                                                                .publishDatabaseChange(
                                                                                        "player-identities-migrated",
                                                                                        DatabaseSyncDomain
                                                                                                .PLAYER,
                                                                                        DatabaseSyncDomain
                                                                                                .TEAM,
                                                                                        DatabaseSyncDomain
                                                                                                .RANK);
                                                                        completed.complete(changed);
                                                                    } catch (
                                                                            RuntimeException
                                                                                    failure) {
                                                                        completed
                                                                                .completeExceptionally(
                                                                                        failure);
                                                                    }
                                                                });
                                                return completed;
                                            });
                        });
    }

    /**
     * Removes every durable Core identity outside the allowlist, then reconciles database-backed
     * caches.
     */
    public CompletionStage<PlayerUnknownRemovalResult> removeUnknown(
            @NotNull Set<UUID> allowedUuids) {
        return plugin.getDatabaseManager()
                .query(() -> playerDao.removeUnknown(allowedUuids))
                .thenCompose(
                        result -> {
                            invalidateDatabaseIdentityCache();
                            CompletableFuture<Void> teams =
                                    plugin.getTeamManager()
                                            .refreshFormalTeamsFromDatabase()
                                            .toCompletableFuture();
                            CompletableFuture<Void> daily =
                                    plugin.getDailyStatsManager()
                                            .reloadFromDatabase()
                                            .toCompletableFuture();
                            return CompletableFuture.allOf(teams, daily)
                                    .thenApply(ignored -> result);
                        })
                .thenCompose(
                        result -> {
                            CompletableFuture<PlayerUnknownRemovalResult> completed =
                                    new CompletableFuture<>();
                            Bukkit.getScheduler()
                                    .runTask(
                                            plugin,
                                            () -> {
                                                try {
                                                    plugin.getRankManager()
                                                            .refreshAfterPendingPointWrites();
                                                    plugin.getRedisManager()
                                                            .publishDatabaseChange(
                                                                    "player-unknown-removed",
                                                                    DatabaseSyncDomain.PLAYER,
                                                                    DatabaseSyncDomain.TEAM,
                                                                    DatabaseSyncDomain.RANK);
                                                    completed.complete(result);
                                                } catch (RuntimeException failure) {
                                                    completed.completeExceptionally(failure);
                                                }
                                            });
                            return completed;
                        });
    }

    @NotNull
    public PlayerIdentityMigrationResult prepareIdentity(
            @NotNull String username, @NotNull UUID currentUuid) {
        PlayerIdentityMigrationResult modeFailure = validateOnlineUuid(username, currentUuid);
        if (modeFailure != null) {
            plugin.getLogger()
                    .severe(
                            LogText.formatModuleLog(
                                    "Player",
                                    "IdentitySync",
                                    MessageConfig.logText(
                                            "logs.server.identity.mode-check-failed",
                                            username,
                                            currentUuid,
                                            modeFailure.failureReason())));
            return modeFailure;
        }
        String normalizedName = normalizeName(username);
        PlayerIdentityMigrationResult result;
        Object identityLock =
                identityLocks[Math.floorMod(normalizedName.hashCode(), identityLocks.length)];
        synchronized (identityLock) {
            // Read the epoch first: a roster change during the query must make this result stale.
            long rosterEpoch = plugin.getTeamManager().rosterEpoch();
            result =
                    playerDao
                            .synchronizeIdentity(username, currentUuid)
                            .withRosterEpoch(rosterEpoch);
        }

        if (!result.successful()) {
            plugin.getLogger()
                    .severe(
                            LogText.formatModuleLog(
                                    "Player",
                                    "IdentitySync",
                                    MessageConfig.logText(
                                            "logs.server.identity.sync-failed",
                                            username,
                                            currentUuid,
                                            result.failureReason())));
        } else if (result.changed()) {
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "Player",
                                    "IdentitySync",
                                    MessageConfig.logText(
                                            "logs.server.identity.migrated",
                                            username,
                                            result.previousUuids(),
                                            currentUuid,
                                            result.membership() == null
                                                    ? null
                                                    : result.membership().teamId(),
                                            result.migratedPointRows())));
        }
        return result;
    }

    /** Resolves the configured server identity without blocking the server thread. */
    public CompletionStage<UUID> resolvePlayerUUID(@NotNull String name) {
        return resolvePlayerUUID(name, null);
    }

    /**
     * A selected identity must still resolve to its original UUID before any cache or DB update.
     */
    public CompletionStage<UUID> resolvePlayerUUID(
            @NotNull String name, @Nullable UUID expectedUuid) {
        if (!name.matches("[A-Za-z0-9_]{3,16}")) {
            return CompletableFuture.failedFuture(
                    new PlayerUuidLookupException(
                            PlayerUuidLookupException.Reason.INVALID_USERNAME,
                            "Invalid Minecraft username: " + name));
        }
        Player online =
                Bukkit.getOnlinePlayers().stream()
                        .filter(player -> player.getName().equalsIgnoreCase(name))
                        .findFirst()
                        .orElse(null);
        if (online != null) {
            if (expectedUuid != null && !expectedUuid.equals(online.getUniqueId()))
                return CompletableFuture.failedFuture(selectedIdentityChanged(name));
            PlayerIdentityMigrationResult modeFailure =
                    validateOnlineUuid(online.getName(), online.getUniqueId());
            if (modeFailure != null) {
                return CompletableFuture.failedFuture(
                        new PlayerUuidLookupException(
                                PlayerUuidLookupException.Reason.IDENTITY_CONFLICT,
                                modeFailure.failureReason()));
            }
            cacheIdentity(online.getName(), online.getUniqueId(), java.util.Set.of());
            return CompletableFuture.completedFuture(online.getUniqueId());
        }
        CompletableFuture<UUID> resolved = new CompletableFuture<>();
        plugin.getServer()
                .getScheduler()
                .runTaskAsynchronously(
                        plugin,
                        () -> {
                            try {
                                UUID uuid = resolveConfiguredUuid(name);
                                if (expectedUuid != null && !expectedUuid.equals(uuid))
                                    throw selectedIdentityChanged(name);
                                PlayerIdentityMigrationResult migration =
                                        playerDao.synchronizeIdentity(name, uuid);
                                if (!migration.successful()) {
                                    throw new PlayerUuidLookupException(
                                            PlayerUuidLookupException.Reason.IDENTITY_CONFLICT,
                                            migration.failureReason() == null
                                                    ? "Core identity conflict for " + name
                                                    : migration.failureReason());
                                }
                                cacheIdentity(name, uuid, migration.previousUuids());
                                if (migration.changed()) {
                                    plugin.getRedisManager()
                                            .publishDatabaseChange(
                                                    "player-identity-resolved",
                                                    DatabaseSyncDomain.PLAYER,
                                                    DatabaseSyncDomain.TEAM,
                                                    DatabaseSyncDomain.RANK);
                                }
                                resolved.complete(uuid);
                            } catch (Exception failure) {
                                resolved.completeExceptionally(failure);
                            }
                        });
        return resolved;
    }

    private static PlayerUuidLookupException selectedIdentityChanged(String name) {
        return new PlayerUuidLookupException(
                PlayerUuidLookupException.Reason.IDENTITY_CONFLICT,
                "Selected player identity changed for " + name);
    }

    /**
     * Resolves an offline player's UUID from the configured source without changing stored data.
     * This is never used for an online player: its UUID always comes from the proxy/Bukkit login
     * profile.
     */
    public UUID resolveConfiguredUuid(@NotNull String name) throws PlayerUuidLookupException {
        if (!name.matches("[A-Za-z0-9_]{3,16}")) {
            throw new PlayerUuidLookupException(
                    PlayerUuidLookupException.Reason.INVALID_USERNAME,
                    "Invalid Minecraft username: " + name);
        }
        if (uuidSource == PlayerUuidSource.PROFILE_UUID) {
            var resolver = profileUuidResolver;
            if (resolver == null)
                throw new PlayerUuidLookupException(
                        PlayerUuidLookupException.Reason.SERVICE_UNAVAILABLE,
                        "Player profiles are unavailable");
            return resolver.resolve(CCConfig.IDENTITY_PROFILE_API_BASE_URL, name);
        }
        return AuthIdentity.offlineUuid(name);
    }

    /** Returns a failed migration when an injected UUID contradicts OFFLINE mode. */
    private @Nullable PlayerIdentityMigrationResult validateOnlineUuid(
            @NotNull String username, @NotNull UUID currentUuid) {
        if (uuidSource != PlayerUuidSource.OFFLINE) return null;
        UUID expected = AuthIdentity.vanillaOfflineUuid(username);
        if (expected.equals(currentUuid)) return null;
        return PlayerIdentityMigrationResult.failed(
                username,
                currentUuid,
                "identity.mode=OFFLINE requires UUID "
                        + expected
                        + " but login supplied "
                        + currentUuid);
    }

    public String getPlayerName(@NotNull UUID uuid) {
        return getCachedPlayerName(uuid);
    }

    /** Non-blocking identity lookup for presentation paths which must never query the database. */
    public @NotNull String getCachedPlayerName(@NotNull UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        return cachedPlayerName.getOrDefault(uuid, "unknown");
    }

    /** Loads historical identities away from the server thread for GUI selectors. */
    public CompletionStage<List<PlayerEntry>> getKnownPlayersAsync() {
        CompletableFuture<List<PlayerEntry>> result = new CompletableFuture<>();
        plugin.getServer()
                .getScheduler()
                .runTaskAsynchronously(
                        plugin,
                        () -> {
                            try {
                                result.complete(List.copyOf(playerDao.getPlayerList()));
                            } catch (Exception failure) {
                                result.completeExceptionally(failure);
                            }
                        });
        return result;
    }

    /** Drops database-backed identity lookups after a change published by another Core instance. */
    public void invalidateDatabaseIdentityCache() {
        cachedPlayerUUID.clear();
        cachedPlayerName.clear();
    }

    public ChampionshipPlayer getPlayer(@NotNull UUID uuid) {
        ChampionshipPlayer championshipPlayer = cachedPlayers.get(uuid);
        if (championshipPlayer == null) return addPlayer(uuid);
        return championshipPlayer;
    }

    public ChampionshipPlayer getPlayer(@NotNull Player player) {
        return getPlayer(player.getUniqueId());
    }

    /** Seeds the non-blocking identity cache from an authoritative team/database snapshot. */
    public void cacheKnownIdentity(@NotNull String username, @NotNull UUID currentUuid) {
        cacheIdentity(username, currentUuid, java.util.Set.of());
    }

    private void cacheIdentity(
            @NotNull String username,
            @NotNull UUID currentUuid,
            @NotNull java.util.Set<UUID> previousUuids) {
        String normalizedName = normalizeName(username);
        UUID replacedUuid = cachedPlayerUUID.put(normalizedName, currentUuid);
        if (replacedUuid != null && !replacedUuid.equals(currentUuid)) {
            cachedPlayerName.remove(replacedUuid);
            cachedPlayers.remove(replacedUuid);
        }
        for (UUID previousUuid : previousUuids) {
            if (previousUuid.equals(currentUuid)) continue;
            String previousName = cachedPlayerName.remove(previousUuid);
            if (previousName != null)
                cachedPlayerUUID.remove(normalizeName(previousName), previousUuid);
            cachedPlayers.remove(previousUuid);
        }
        String oldName = cachedPlayerName.put(currentUuid, username);
        if (oldName != null && !oldName.equalsIgnoreCase(username))
            cachedPlayerUUID.remove(normalizeName(oldName), currentUuid);
    }

    private static String normalizeName(@NotNull String username) {
        return username.toLowerCase(Locale.ROOT);
    }
}

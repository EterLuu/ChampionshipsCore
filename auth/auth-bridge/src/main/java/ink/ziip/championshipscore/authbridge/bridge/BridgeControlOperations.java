package ink.ziip.championshipscore.authbridge.bridge;

import static ink.ziip.championshipscore.auth.AuthIdentity.parseUuid;
import static ink.ziip.championshipscore.auth.AuthIdentity.requireUsername;
import static ink.ziip.championshipscore.authbridge.bridge.BridgeSynchronizer.awaitCore;
import static ink.ziip.championshipscore.authbridge.bridge.BridgeSynchronizer.requirePasswordHash;
import static ink.ziip.championshipscore.authbridge.bridge.LocalAccessState.canonicalAccount;

import ink.ziip.championshipscore.authbridge.authme.AuthMeHashStore;
import ink.ziip.championshipscore.authbridge.bridge.BridgeSynchronizer.RemoveUnknownAllowlist;
import ink.ziip.championshipscore.authbridge.model.BridgeControlJob;
import ink.ziip.championshipscore.authbridge.model.BridgeControlPlayer;
import ink.ziip.championshipscore.spi.player.entry.PlayerUnknownRemovalResult;
import ink.ziip.championshipscore.spi.player.entry.PlayerUuidMigration;
import ink.ziip.championshipscore.spi.player.event.PlayerIdentityMigrationEvent;
import ink.ziip.championshipscore.spi.player.event.PlayerUnknownRemovalEvent;

import org.bukkit.Bukkit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Validates complete control payloads before invoking Core or AuthMe. */
record BridgeControlOperations(
        AuthMeHashStore authMe, LocalAccessState state, BridgeUuidResolver uuidResolver) {
    Map<String, Object> execute(BridgeControlJob job) throws Exception {
        return switch (job.operation()) {
            case "IDENTITY_MODE_MIGRATION" -> migrateIdentities(job);
            case "AUTHME_IMPORT_MISSING" -> importMissing(job);
            case "AUTHME_REMOVE_UNKNOWN" -> removeUnknown(job);
            default ->
                    throw new IllegalArgumentException(
                            "Unknown control operation: " + job.operation());
        };
    }

    private Map<String, Object> migrateIdentities(BridgeControlJob job) {
        List<PlayerUuidMigration> coreMigrations = new ArrayList<>();
        List<AuthMeHashStore.UuidMigration> authMeMigrations = new ArrayList<>();
        Map<String, String> uuidsByAccount = new LinkedHashMap<>();
        Set<String> accountIds = new LinkedHashSet<>();
        Set<UUID> targetUuids = new LinkedHashSet<>();
        for (BridgeControlPlayer player : requirePlayers(job)) {
            String username = requireUsername(player.username());
            String accountId = canonicalAccount(player.accountId());
            if (!accountIds.add(accountId))
                throw new IllegalArgumentException("Duplicate accountId in identity migration");
            UUID fromUuid = parseUuid(player.fromUuid(), "fromUuid");
            UUID toUuid = parseUuid(player.toUuid(), "toUuid");
            if (!targetUuids.add(toUuid))
                throw new IllegalArgumentException("Duplicate toUuid in identity migration");
            coreMigrations.add(new PlayerUuidMigration(username, fromUuid, toUuid));
            authMeMigrations.add(new AuthMeHashStore.UuidMigration(username, fromUuid, toUuid));
            uuidsByAccount.put(accountId, toUuid.toString());
        }

        int coreChanged = notifyCoreIdentityMigration(coreMigrations);
        AuthMeHashStore.ReconcileResult authMeResult = authMe.migrateUuids(authMeMigrations);
        try {
            state.migrateIdentityUuids(uuidsByAccount);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Unable to save migrated access state", failure);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("players", coreMigrations.size());
        result.put("coreChanged", coreChanged);
        result.put("authMeChanged", authMeResult.changed());
        result.put("authMeMissing", authMeResult.missing());
        return result;
    }

    private Map<String, Object> importMissing(BridgeControlJob job) {
        List<BridgeControlPlayer> players = requirePlayers(job);
        Set<String> accountIds = new LinkedHashSet<>();
        for (var player : players) {
            if (!accountIds.add(canonicalAccount(player.accountId())))
                throw new IllegalArgumentException("Duplicate accountId in account import");
        }
        List<AuthMeHashStore.ProvisionAccount> accounts =
                players.stream()
                        .map(
                                player ->
                                        new AuthMeHashStore.ProvisionAccount(
                                                requireUsername(player.username()),
                                                requirePasswordHash(player.passwordHash()),
                                                resolveControlPlayerUuid(player)))
                        .toList();
        AuthMeHashStore.ReconcileResult imported = authMe.importMissing(accounts);
        return Map.of("examined", imported.examined(), "imported", imported.changed());
    }

    private UUID resolveControlPlayerUuid(BridgeControlPlayer player) {
        return uuidResolver.resolve(
                requireUsername(player.username()), player.uuidSource(), player.minecraftUuid());
    }

    private Map<String, Object> removeUnknown(BridgeControlJob job) throws Exception {
        RemoveUnknownAllowlist allowlist = parseRemoveUnknownAllowlist(requirePlayers(job));
        PlayerUnknownRemovalResult coreResult = notifyCoreUnknownRemoval(allowlist.uuids());
        AuthMeHashStore.ReconcileResult removed = authMe.removeUnknown(allowlist.usernames());
        state.retainIdentities(allowlist.usernames());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("examined", removed.examined());
        result.put("removed", removed.changed());
        result.put("coreExaminedUuids", coreResult.examinedUuids());
        result.put("coreRemovedUuids", coreResult.removedUuids().size());
        result.put("coreRemovedRows", coreResult.removedRows());
        result.put("coreRemovedRowsByTable", coreResult.removedRowsByTable());
        return result;
    }

    RemoveUnknownAllowlist parseRemoveUnknownAllowlist(List<BridgeControlPlayer> players) {
        Set<String> usernames = new LinkedHashSet<>();
        Set<String> accountIds = new LinkedHashSet<>();
        Set<UUID> allowedUuids = new LinkedHashSet<>();
        for (BridgeControlPlayer player : players) {
            String username = requireUsername(player.username());
            if (!usernames.add(username.toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate username in unknown removal");
            }
            if (!accountIds.add(canonicalAccount(player.accountId()))) {
                throw new IllegalArgumentException("Duplicate accountId in unknown removal");
            }
            if (!allowedUuids.add(resolveControlPlayerUuid(player))) {
                throw new IllegalArgumentException("Duplicate Minecraft UUID in unknown removal");
            }
        }
        return new RemoveUnknownAllowlist(usernames, allowedUuids);
    }

    private int notifyCoreIdentityMigration(List<PlayerUuidMigration> players) {
        PlayerIdentityMigrationEvent event = new PlayerIdentityMigrationEvent(players);
        Bukkit.getPluginManager().callEvent(event);
        return awaitCore(event.completion(), "identity migration");
    }

    private PlayerUnknownRemovalResult notifyCoreUnknownRemoval(Set<UUID> allowedUuids) {
        PlayerUnknownRemovalEvent event = new PlayerUnknownRemovalEvent(allowedUuids);
        Bukkit.getPluginManager().callEvent(event);
        return awaitCore(event.completion(), "unknown player removal");
    }

    private static List<BridgeControlPlayer> requirePlayers(BridgeControlJob job) {
        if (job.players() == null)
            throw new IllegalArgumentException("Control job has no player list");
        return job.players();
    }
}

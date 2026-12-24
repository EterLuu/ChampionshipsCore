package ink.ziip.championshipscore.core.player.entry;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;

/**
 * One authoritative player identity. A conflict fails before any team or history is changed.
 *
 * @param rosterEpoch the formal roster epoch observed before the membership was read
 */
public record PlayerIdentityMigrationResult(
        @NotNull String username,
        @Nullable UUID currentUuid,
        @NotNull Set<UUID> previousUuids,
        @Nullable Membership membership,
        int migratedPointRows,
        boolean changed,
        boolean successful,
        @Nullable String failureReason,
        long rosterEpoch) {
    public record Membership(int teamId, boolean substitute) {}

    public PlayerIdentityMigrationResult {
        previousUuids = Set.copyOf(previousUuids);
    }

    public PlayerIdentityMigrationResult(
            @NotNull String username,
            @Nullable UUID currentUuid,
            @NotNull Set<UUID> previousUuids,
            @Nullable Membership membership,
            int migratedPointRows,
            boolean changed,
            boolean successful,
            @Nullable String failureReason) {
        this(
                username,
                currentUuid,
                previousUuids,
                membership,
                migratedPointRows,
                changed,
                successful,
                failureReason,
                0L);
    }

    public PlayerIdentityMigrationResult withRosterEpoch(long epoch) {
        return new PlayerIdentityMigrationResult(
                username,
                currentUuid,
                previousUuids,
                membership,
                migratedPointRows,
                changed,
                successful,
                failureReason,
                epoch);
    }

    public static PlayerIdentityMigrationResult failed(
            @NotNull String username, @Nullable UUID currentUuid, @NotNull String reason) {
        return new PlayerIdentityMigrationResult(
                username, currentUuid, Set.of(), null, 0, false, false, reason);
    }
}

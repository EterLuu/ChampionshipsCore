package ink.ziip.championshipscore.database.team;

import ink.ziip.championshipscore.api.team.entry.TeamEntry;
import ink.ziip.championshipscore.api.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.api.team.entry.TeamMemberEntry;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface TeamDao {
    List<TeamEntry> getTeamList();

    int addTeam(@NotNull String name, @NotNull String colorName, @NotNull String colorCode);

    void deleteTeam(int teamId);

    /** Atomically deletes members and their owning team. */
    boolean deleteTeamCascade(int teamId);

    Set<TeamMemberEntry> getTeamMembers(int teamId);

    @Nullable
    Set<TeamMemberEntry> getTeamMembers(@NotNull String username);

    void deleteTeamMembers(int teamId);

    void deleteTeamMember(UUID uuid);

    boolean deleteTeamMember(int teamId, @NotNull UUID uuid);

    boolean addTeamMember(int teamId, @NotNull UUID uuid, @NotNull String username);

    /**
     * Atomically moves this UUID. A conflicting name belonging to another UUID rejects the move;
     * identity migration is never implicit in a roster operation.
     */
    boolean moveTeamMember(int teamId, @NotNull UUID uuid, @NotNull String username);

    /**
     * Replaces the formal roster in one transaction. {@code resetScores} starts a fresh event score
     * epoch (invalidates points, clears game order, recreates teams); otherwise team ids are kept
     * by color slot and only names, colors and members change.
     */
    boolean replaceAllTeams(@NotNull List<TeamImportEntry> teams, boolean resetScores);
}

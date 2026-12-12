package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamOverlay;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import org.bukkit.plugin.Plugin;
import org.bukkit.scoreboard.Team;

import java.util.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Owns scoreboard membership and restoration for a single Worker match. */
final class WorkerTeamProjection {
    private final Plugin plugin;
    private final MatchManifest manifest;
    private final NativeTeamService nativeTeams;
    private final NativeTeamOverlay nativeTeamOverlay;
    private final Map<Integer, Team> nativeScoreboardTeams = new HashMap<>();
    private boolean nativeTeamsAvailable;

    WorkerTeamProjection(Plugin plugin, MatchManifest manifest, NativeTeamService service) {
        this.plugin = plugin;
        this.manifest = manifest;
        nativeTeams = service;
        nativeTeamsAvailable = service.mutationSupported();
        nativeTeamOverlay = service.newOverlay();
    }

    void create() {
        if (!nativeTeamsAvailable) return;
        clear();
        try {
            for (TeamSnapshot team : manifest.teams()) {
                String scoreboardId = nativeTeamId(team.id());
                Team nativeTeam =
                        nativeTeams.replaceTeam(
                                scoreboardId,
                                team.name(),
                                team.colorName(),
                                team.colorCode(),
                                List.of(),
                                Team.OptionStatus.ALWAYS);
                nativeTeamOverlay.own(nativeTeam);
                nativeScoreboardTeams.put(team.id(), nativeTeam);
            }
        } catch (UnsupportedOperationException unsupported) {
            disable(unsupported);
            return;
        }
        for (PlayerSnapshot participant : manifest.participants()) {
            if (participant.role() == ParticipantRole.PLAYER) {
                assign(participant, participant.username());
            }
        }
    }

    void assign(PlayerSnapshot participant, String username) {
        if (!nativeTeamsAvailable) return;
        if (participant.role() != ParticipantRole.PLAYER || participant.teamId() == null) return;
        Team target = nativeScoreboardTeams.get(participant.teamId());
        if (target == null || username == null || username.isBlank()) return;

        try {
            nativeTeamOverlay.assign(participant.uuid(), username, target);
        } catch (UnsupportedOperationException unsupported) {
            disable(unsupported);
        }
    }

    void remove(Set<UUID> playerIds) {
        if (!nativeTeamsAvailable) return;
        for (UUID playerId : playerIds) {
            try {
                nativeTeamOverlay.release(playerId);
            } catch (UnsupportedOperationException unsupported) {
                disable(unsupported);
                return;
            }
        }
    }

    void clear() {
        if (!nativeTeamsAvailable) {
            nativeScoreboardTeams.clear();
            return;
        }
        nativeTeamOverlay.close();
        nativeScoreboardTeams.clear();
    }

    private void disable(UnsupportedOperationException unsupported) {
        if (!nativeTeamsAvailable) return;
        nativeTeamsAvailable = false;
        nativeTeams.markMutationUnsupported();
        try {
            nativeTeamOverlay.close();
        } catch (UnsupportedOperationException ignored) {
            // The same platform limitation may also reject cleanup operations.
        }
        nativeScoreboardTeams.clear();
        plugin.getLogger()
                .warning(
                        "Native Bingo team projection is unavailable on this platform; "
                                + "continuing without native scoreboard teams ("
                                + unsupported.getMessage()
                                + ")");
    }

    static String nativeTeamId(int teamId) {
        if (teamId < 0) throw new IllegalArgumentException("teamId must be non-negative");
        return "ccb_" + Integer.toString(teamId, 36);
    }
}

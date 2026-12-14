package ink.ziip.championshipscore.core.team.entry;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A complete formal team read with its members in the same database snapshot. */
public record FormalTeamSnapshot(
        int id,
        String name,
        String colorName,
        String colorCode,
        Map<UUID, String> members,
        Set<UUID> substitutes) {
    public FormalTeamSnapshot {
        members = Map.copyOf(members);
        substitutes = Set.copyOf(substitutes);
    }
}

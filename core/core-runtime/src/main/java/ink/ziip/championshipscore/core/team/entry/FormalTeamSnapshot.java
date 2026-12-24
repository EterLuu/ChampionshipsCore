package ink.ziip.championshipscore.core.team.entry;

import ink.ziip.championshipscore.spi.team.TeamEntrantKind;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** A complete formal team read with its members in the same database snapshot. */
public record FormalTeamSnapshot(
        int id,
        String name,
        String colorName,
        String colorCode,
        TeamEntrantKind entrantKind,
        Map<UUID, String> members,
        Set<UUID> substitutes) {
    public FormalTeamSnapshot {
        entrantKind = Objects.requireNonNullElse(entrantKind, TeamEntrantKind.HUMAN);
        members = Map.copyOf(members);
        substitutes = Set.copyOf(substitutes);
    }

    public FormalTeamSnapshot(
            int id,
            String name,
            String colorName,
            String colorCode,
            Map<UUID, String> members,
            Set<UUID> substitutes) {
        this(id, name, colorName, colorCode, TeamEntrantKind.HUMAN, members, substitutes);
    }
}

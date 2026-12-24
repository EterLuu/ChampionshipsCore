package ink.ziip.championshipscore.core.team.entry;

import ink.ziip.championshipscore.spi.team.TeamEntrantKind;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record TeamImportEntry(
        @NotNull String name,
        @NotNull String colorName,
        @NotNull String colorCode,
        @NotNull TeamEntrantKind entrantKind,
        @NotNull List<Member> members) {
    public TeamImportEntry {
        entrantKind = Objects.requireNonNullElse(entrantKind, TeamEntrantKind.HUMAN);
    }

    public TeamImportEntry(
            @NotNull String name,
            @NotNull String colorName,
            @NotNull String colorCode,
            @NotNull List<Member> members) {
        this(name, colorName, colorCode, TeamEntrantKind.HUMAN, members);
    }

    public record Member(@NotNull UUID uuid, @NotNull String username, boolean isSubstitute) {
        public Member(@NotNull UUID uuid, @NotNull String username) {
            this(uuid, username, false);
        }
    }
}

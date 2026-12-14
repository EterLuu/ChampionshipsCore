package ink.ziip.championshipscore.api.finale;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

/** Describes one game exposed through the championship finale command surface. */
public record FinaleGameDefinition(
        @NotNull GameTypeEnum gameType,
        @NotNull String defaultArea,
        boolean supportsPartialRoster) {
    public @NotNull String commandName() {
        return gameType.commandName();
    }
}

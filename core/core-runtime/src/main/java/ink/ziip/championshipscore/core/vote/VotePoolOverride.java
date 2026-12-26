package ink.ziip.championshipscore.core.vote;

import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public record VotePoolOverride(boolean restricted, @NotNull List<GameTypeEnum> games) {
    public static final VotePoolOverride ALL = new VotePoolOverride(false, List.of());

    public VotePoolOverride {
        games =
                restricted
                        ? games.stream().filter(VotePoolOverride::isScoringGame).distinct().toList()
                        : List.of();
    }

    public static boolean isScoringGame(@Nullable GameTypeEnum game) {
        return game != null
                && game != GameTypeEnum.MineHunt
                && !FinaleGameRegistry.isRegistered(game);
    }

    public static VotePoolOverride fromEvent(@Nullable EventStateStore.ActiveEvent active) {
        if (active == null || active.archived() || active.games().isEmpty()) return ALL;
        return new VotePoolOverride(
                true, active.games().stream().map(EventStateStore.EventGame::type).toList());
    }
}

package ink.ziip.championshipscore.core.daily.adapter;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.daily.DailyGameAdapter;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Starts one idle published End arena with exactly two transient DAILY teams. */
public final class DragonEggCarnivalDailyGameAdapter implements DailyGameAdapter {
    private final RuntimePlugin plugin;

    public DragonEggCarnivalDailyGameAdapter(@NotNull RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull GameTypeEnum game() {
        return GameTypeEnum.DragonEggCarnival;
    }

    @Override
    public int availableSlots() {
        return candidates().size();
    }

    @Override
    public @NotNull CompletionStage<StartResult> start(@NotNull Attempt request) {
        if (!request.active()) return CompletableFuture.completedFuture(null);
        var teams = request.teams();
        if (teams.size() != 2) return CompletableFuture.completedFuture(null);
        for (var area : candidates()) {
            if (plugin.getGameManager()
                    .admission()
                    .startFinale(
                            GameTypeEnum.DragonEggCarnival,
                            area.getGameConfig().getConfigName(),
                            teams.get(0),
                            teams.get(1),
                            null,
                            false,
                            false,
                            GameRunMode.DAILY)) {
                return CompletableFuture.completedFuture(
                        new StartResult(area.getGameConfig().getConfigName(), area));
            }
        }
        return CompletableFuture.completedFuture(null);
    }

    private @NotNull List<? extends BaseGameInstance> candidates() {
        return plugin.getGameManager().getAreaManager(game()).getRuntimeInstances().stream()
                .filter(plugin.getGameManager().admission()::isDailyCandidate)
                .sorted(
                        Comparator.comparing(
                                area -> area.getGameConfig().getConfigName(),
                                String.CASE_INSENSITIVE_ORDER))
                .toList();
    }
}

package ink.ziip.championshipscore.api.daily.adapter;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyGameAdapter;
import ink.ziip.championshipscore.api.game.decarnival.runtime.DragonEggCarnivalArea;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Starts one idle published End arena with exactly two transient DAILY teams. */
public final class DragonEggCarnivalDailyGameAdapter implements DailyGameAdapter {
    private final ChampionshipsCore plugin;

    public DragonEggCarnivalDailyGameAdapter(@NotNull ChampionshipsCore plugin) {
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
        for (DragonEggCarnivalArea area : candidates()) {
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

    private @NotNull List<DragonEggCarnivalArea> candidates() {
        return plugin
                .getGameManager()
                .manager(GameModule.DRAGON_EGG_CARNIVAL)
                .getRuntimeInstances()
                .stream()
                .filter(area -> area.getGameStageEnum() == GameStageEnum.WAITING)
                .filter(area -> plugin.getDailyManager().session(area) == null)
                .filter(
                        area ->
                                plugin.getPrepareSessionManager()
                                        .canStart(
                                                GameTypeEnum.DragonEggCarnival,
                                                area.getGameConfig().getConfigName()))
                .sorted(
                        Comparator.comparing(
                                area -> area.getGameConfig().getConfigName(),
                                String.CASE_INSENSITIVE_ORDER))
                .toList();
    }
}

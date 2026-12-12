package ink.ziip.championshipscore.api.daily.adapter;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyGameAdapter;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;

/** All local multi-team games admit an explicit runtime slot from the existing arena registry. */
public record MultiTeamDailyGameAdapter(ChampionshipsCore plugin, GameTypeEnum game)
        implements DailyGameAdapter {
    @Override
    public int availableSlots() {
        return (int) candidates().count();
    }

    @Override
    public @NotNull CompletionStage<StartResult> start(@NotNull Attempt request) {
        if (!request.active()) return CompletableFuture.completedFuture(null);
        var teams = request.teams();
        if (teams.isEmpty() || (game == GameTypeEnum.LaserShowdown && teams.size() < 2))
            return CompletableFuture.completedFuture(null);
        var order =
                Comparator.comparing(
                                (BaseMultiTeamGameInstance area) ->
                                        area.getGameConfig().getConfigName(),
                                game == GameTypeEnum.CraftingFeast
                                        ? Comparator.<String>naturalOrder()
                                        : String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(BaseMultiTeamGameInstance::getCopyIndex);
        for (var instance : candidates().sorted(order).toList()) {
            if (plugin.getGameManager()
                    .admission()
                    .startMulti(
                            game,
                            instance,
                            false,
                            GameRunMode.DAILY,
                            teams,
                            ink.ziip.championshipscore.api.game.start.ArenaSelection.all()))
                return CompletableFuture.completedFuture(
                        new StartResult(instance.getGameConfig().getConfigName(), instance));
        }
        return CompletableFuture.completedFuture(null);
    }

    private Stream<BaseMultiTeamGameInstance> candidates() {
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null) return Stream.empty();
        return manager.getRuntimeInstances().stream()
                .map(BaseMultiTeamGameInstance.class::cast)
                .filter(area -> area.getGameStageEnum() == GameStageEnum.WAITING)
                .filter(area -> plugin.getDailyManager().session(area) == null)
                .filter(
                        area ->
                                !(area instanceof LaserShowdownTeamArea laser)
                                        || !laser.getPlayableArenaIndices().isEmpty())
                .filter(
                        area ->
                                plugin.getPrepareSessionManager()
                                        .canStart(game, area.getGameConfig().getConfigName()));
    }
}

package ink.ziip.championshipscore.api.daily.adapter;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.daily.DailyGameAdapter;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Explicit-roster bridge for both local and remote Bingo execution. */
public final class BingoDailyGameAdapter implements DailyGameAdapter {
    private final CorePlugin plugin;

    public BingoDailyGameAdapter(CorePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull GameTypeEnum game() {
        return GameTypeEnum.Bingo;
    }

    @Override
    public int availableSlots() {
        return plugin.getDailyManager().isGameRunning(GameTypeEnum.Bingo) ? 0 : 1;
    }

    @Override
    public @NotNull CompletionStage<StartResult> start(@NotNull Attempt request) {
        if (!request.active()) return CompletableFuture.completedFuture(null);
        var teams = request.teams();
        return plugin.getDailyManager()
                .beginBingoVote(teams)
                .thenCompose(
                        variant ->
                                variant == null
                                        ? CompletableFuture.completedFuture(null)
                                        : start(request, variant));
    }

    private @NotNull CompletionStage<StartResult> start(
            @NotNull Attempt request,
            @NotNull ink.ziip.championshipscore.protocol.BingoVariantRules variant) {
        var teams = request.teams();
        List<String> maps =
                plugin
                        .getGameManager()
                        .getAreaManager(GameTypeEnum.Bingo)
                        .getAreaNameList()
                        .stream()
                        .sorted()
                        .toList();
        CompletionStage<StartResult> attempt = CompletableFuture.completedFuture(null);
        for (String map : maps) {
            attempt =
                    attempt.thenComposeAsync(
                            started -> {
                                if (started != null)
                                    return CompletableFuture.completedFuture(started);
                                if (!request.active())
                                    return CompletableFuture.completedFuture(null);
                                return plugin.getGameManager()
                                        .admission()
                                        .startBingo(map, false, GameRunMode.DAILY, teams, variant)
                                        .thenApply(
                                                accepted -> {
                                                    if (!accepted || !request.active()) return null;
                                                    BaseGameInstance instance =
                                                            plugin.getGameManager()
                                                                    .getActiveTeamInstance(
                                                                            teams.getFirst());
                                                    return instance == null
                                                            ? null
                                                            : new StartResult(map, instance);
                                                });
                            },
                            task -> org.bukkit.Bukkit.getScheduler().runTask(plugin, task));
        }
        return attempt;
    }
}

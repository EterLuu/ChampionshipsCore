package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.EventStartSelection;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import java.util.*;
import java.util.concurrent.*;

/** Pairing and standings are the only differences from a single-arena round. */
final class PairedSchedule extends RoundSchedule {
    private final List<List<TwoVTwoVector>> rounds = new ArrayList<>();
    private final Set<String> opponents = new HashSet<>();
    private final Map<ChampionshipTeam, Double> standings = new HashMap<>();
    private List<ChampionshipTeam> teams = List.of();
    private String failure;

    PairedSchedule(CorePlugin plugin, ScheduleManager owner, GameTypeEnum game) {
        super(plugin, owner, game);
    }

    @Override
    protected boolean prepareSchedule(EventStartSelection plan) {
        failure = null;
        List<ChampionshipTeam> draw = new ArrayList<>(plan.roster().teams());
        Collections.shuffle(draw);
        var seeded =
                FormalPairingScheduler.roundRobin(
                        draw, FormalPairingScheduler.seededRounds(draw.size()));
        if (seeded.isEmpty()) return reject("Invalid paired roster: " + gameTypeEnum.name());
        if (gameTypeEnum == GameTypeEnum.ParkourTag) {
            for (var team : draw)
                if (!GameTypeEnum.coversChaserRounds(
                        team.getMembers().size(),
                        plan.rounds().size(),
                        CCConfig.PARKOUR_TAG_MAX_CHASER_TIMES))
                    return reject(
                            MessageConfig.codeText("parkour-tag-area.no-chaser", team.getName()));
        }
        teams = List.copyOf(draw);
        rounds.addAll(seeded);
        rounds.forEach(pairs -> FormalPairingScheduler.rememberOpponents(pairs, opponents));
        return true;
    }

    private boolean reject(String reason) {
        failure = reason;
        plugin.getLogger().warning(gameTypeEnum.name() + " start rejected: " + reason);
        return false;
    }

    @Override
    public String startFailureReason() {
        return failure;
    }

    @Override
    protected void announceMatchups(int number) {
        scheduleManager.presentation().announce(gameTypeEnum, number, rounds.get(number - 1));
    }

    @Override
    protected CompletionStage<Boolean> openRound() {
        var started =
                plugin.getGameManager()
                        .admission()
                        .startPaired(
                                gameTypeEnum,
                                roundMap().name(),
                                rounds.get(subRound - 1),
                                roundMap().copies(),
                                subRound == 1,
                                GameRunMode.EVENT);
        return CompletableFuture.completedFuture(started != null);
    }

    @Override
    protected void recordFinish(BaseGameInstance instance) {
        var pair = (BasePairedGameInstance) instance;
        var winner = pair.getMatchWinner();
        if (winner != null) standings.merge(winner, 1D, Double::sum);
        else {
            standings.merge(pair.getRightChampionshipTeam(), 0.5D, Double::sum);
            standings.merge(pair.getLeftChampionshipTeam(), 0.5D, Double::sum);
        }
    }

    @Override
    protected boolean planNextRound() {
        if (!hasNextRound()) return false;
        if (rounds.size() > subRound) return true;
        var next = FormalPairingScheduler.standingsRound(teams, standings, opponents);
        if (next.isEmpty()) {
            plugin.getLogger()
                    .warning(
                            "No remaining pairing for "
                                    + gameTypeEnum.name()
                                    + " round "
                                    + (subRound + 1));
            return false;
        }
        rounds.add(next);
        FormalPairingScheduler.rememberOpponents(next, opponents);
        return true;
    }

    @Override
    public void endSchedule() {
        super.endSchedule();
        rounds.clear();
        standings.clear();
        opponents.clear();
        teams = List.of();
    }
}

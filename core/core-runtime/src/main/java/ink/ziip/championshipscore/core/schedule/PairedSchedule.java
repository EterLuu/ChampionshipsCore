package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.concurrent.*;

/** Pairing and standings are the only differences from a single-arena round. */
final class PairedSchedule extends RoundSchedule {
    private final List<List<TwoVTwoVector>> rounds = new ArrayList<>();
    private final Set<String> opponents = new HashSet<>();
    private final Map<ChampionshipTeam, Double> standings = new HashMap<>();
    private List<ChampionshipTeam> teams = List.of();
    private String failure;
    private int simultaneous;
    private final List<ChampionshipTeam> byes = new ArrayList<>();

    private void appendDraw(List<TwoVTwoVector> pairs) {
        var bye = FormalPairingScheduler.bye(teams, pairs);
        for (int i = 0; i < pairs.size(); i += simultaneous) {
            rounds.add(List.copyOf(pairs.subList(i, Math.min(i + simultaneous, pairs.size()))));
            byes.add(i == 0 ? bye : null);
        }
    }

    PairedSchedule(RuntimePlugin plugin, ScheduleManager owner, GameTypeEnum game) {
        super(plugin, owner, game);
    }

    @Override
    protected boolean prepareSchedule(EventStartSelection plan) {
        failure = null;
        List<ChampionshipTeam> draw = new ArrayList<>(plan.roster().teams());
        Collections.shuffle(draw);
        simultaneous = plan.rounds().getFirst().copies().indices().size();
        int batches = Math.ceilDiv(draw.size() / 2, simultaneous);
        var seeded = FormalPairingScheduler.openingDraw(draw, plan.rounds().size() / batches);
        if (seeded.isEmpty()) return reject("Invalid paired roster: " + gameTypeEnum.name());
        teams = List.copyOf(draw);
        seeded.forEach(this::appendDraw);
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
        var pairs = rounds.get(number - 1);
        scheduleManager.presentation().announce(gameTypeEnum, number, pairs, byes.get(number - 1));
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
        var bye = byes.get(subRound - 1);
        if (started != null && bye != null)
            plugin.getGameManager()
                    .getSpectatorManager()
                    .routes()
                    .watchBye(started.getFirst(), bye.getMembers());
        return CompletableFuture.completedFuture(started != null);
    }

    @Override
    protected void recordFinish(ArenaSlot<?> pair) {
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
        appendDraw(next);
        FormalPairingScheduler.rememberOpponents(next, opponents);
        return true;
    }

    @Override
    public void endSchedule() {
        super.endSchedule();
        rounds.clear();
        byes.clear();
        standings.clear();
        opponents.clear();
        teams = List.of();
    }
}

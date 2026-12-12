package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.ArenaSelection;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import java.util.*;
import java.util.concurrent.*;

/** Pairing and standings are the only differences from a single-arena round. */
final class PairedSchedule extends RoundSchedule {
    private final List<List<TwoVTwoVector>> rounds = new ArrayList<>();
    private final Set<String> opponents = new HashSet<>();
    private final Map<ChampionshipTeam, Double> standings = new HashMap<>();
    private List<ChampionshipTeam> teams = List.of();
    private String map;
    private String failure;

    PairedSchedule(ChampionshipsCore plugin, GameTypeEnum game) {
        super(plugin, game);
    }

    @Override
    protected boolean prepareSchedule() {
        failure = null;
        List<ChampionshipTeam> draw =
                new ArrayList<>(scheduleManager.participatingTeams(gameTypeEnum));
        Collections.shuffle(draw);
        var seeded =
                FormalPairingScheduler.roundRobin(
                        draw, FormalPairingScheduler.seededRounds(draw.size()));
        if (seeded.isEmpty()) return reject("Invalid paired roster: " + gameTypeEnum.name());
        var maps = FormalEventMapResolver.maps(plugin, gameTypeEnum);
        if (maps.isEmpty()) return reject("No map: " + gameTypeEnum.name());
        map = maps.getFirst();
        if (gameTypeEnum == GameTypeEnum.LaserBox
                && plugin.getConfigurationManager()
                        .getCCConfig()
                        .formalEventMaps(gameTypeEnum)
                        .isEmpty())
            map =
                    maps.stream()
                            .filter(
                                    name ->
                                            plugin.getPrepareSessionManager()
                                                    .canStart(gameTypeEnum, name))
                            .findFirst()
                            .orElse(map);
        String reason = plugin.getPrepareSessionManager().getStartFailureReason(gameTypeEnum, map);
        if (reason != null) return reject(reason);
        var copies = plugin.getGameManager().getAreaManager(gameTypeEnum).getMapInstances(map);
        long available =
                copies.stream()
                        .filter(area -> area.getGameStageEnum() == GameStageEnum.WAITING)
                        .count();
        int required = draw.size() / 2;
        if (available < required)
            return reject(
                    MessageConfig.codeText(
                            switch (gameTypeEnum) {
                                case LaserBox -> "laser-box-schedule-manager.start-game-5";
                                case BattleBox -> "battle-box-schedule-manager.start-battle-box-3";
                                case ParkourTag ->
                                        "parkour-tag-schedule-manager.start-parkour-tag-3";
                                default -> throw new IllegalStateException(gameTypeEnum.name());
                            },
                            required,
                            available));
        try {
            for (var area : copies)
                if (area instanceof LaserBoxArea laser) laser.getGameConfig().validate();
        } catch (RuntimeException invalid) {
            return reject(invalid.getMessage());
        }
        if (gameTypeEnum == GameTypeEnum.ParkourTag)
            plugin.getGameManager().manager(GameModule.PARKOUR_TAG).resetEventState();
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
    public boolean usesMap(String name) {
        return enabled && name.equalsIgnoreCase(map);
    }

    @Override
    public String getArea() {
        return map;
    }

    @Override
    public int getTotalRounds() {
        return FormalPairingScheduler.totalRounds(teams.size());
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
                                map,
                                rounds.get(subRound - 1),
                                ArenaSelection.all(),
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
        if (gameTypeEnum == GameTypeEnum.LaserBox)
            plugin.getGameManager()
                    .manager(GameModule.LASER_BOX)
                    .releaseChoices(scheduleManager.sessionId(gameTypeEnum));
        super.endSchedule();
        rounds.clear();
        standings.clear();
        opponents.clear();
        teams = List.of();
        map = null;
    }
}

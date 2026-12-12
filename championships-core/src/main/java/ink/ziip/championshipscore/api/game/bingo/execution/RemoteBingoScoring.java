package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.PointSubmission;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.DeterministicIds;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.MatchRunMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Replays accepted Worker observations against the frozen lineup, then seals one submission batch.
 */
final class RemoteBingoScoring {
    private final ChampionshipsCore plugin;
    private final RemoteBingoInstance instance;
    private final MatchManifest manifest;
    private final BingoScoringEngine scoring;
    private final Map<Integer, ChampionshipTeam> teams;
    private final List<PointSubmission> awards = new ArrayList<>();
    private List<PointSubmission> sealed;

    RemoteBingoScoring(
            ChampionshipsCore plugin, RemoteBingoInstance instance, MatchManifest manifest) {
        this.plugin = plugin;
        this.instance = instance;
        this.manifest = manifest;
        this.scoring = new BingoScoringEngine(manifest);
        teams = BingoTeamAdapter.byScoringId(instance.getGameTeams());
        if (!teams.keySet().equals(manifest.teamsById().keySet()))
            throw new IllegalArgumentException("Bingo match and manifest have different teams");
    }

    void complete(MatchEvent event) {
        if (sealed != null) throw new IllegalStateException("Bingo scoring already sealed");
        var observation = MatchMessages.completionObservation(event);
        if (observation.observedGameTick() >= manifest.durationSeconds() * 20L)
            throw new IllegalArgumentException("Bingo observation after round deadline");
        var decision = scoring.apply(observation);
        if (!decision.accepted())
            throw new IllegalStateException(
                    "Worker and Core disagree on accepted Bingo observation " + observation.seq());
        for (var award : decision.awards()) {
            instance.applyAward(award.playerId(), award.points());
            if (manifest.runMode().formalEvent() || manifest.runMode().test())
                awards.add(
                        new PointSubmission(
                                DeterministicIds.scoreTransaction(
                                        manifest.matchId(),
                                        manifest.epoch(),
                                        observation.seq(),
                                        award.playerId(),
                                        award.kind()),
                                award.playerId(),
                                null,
                                GameTypeEnum.Bingo,
                                instance.getGameConfig().getAreaName(),
                                manifest.matchId() + ":" + manifest.epoch(),
                                award.points()));
        }
        if (manifest.runMode() != MatchRunMode.DAILY) return;
        boolean cooperative = manifest.scoring().variant().remix() == BingoRemix.COOP;
        for (var entry : teams.entrySet()) {
            int id = entry.getKey();
            if (cooperative || id == observation.teamId())
                plugin.getDailyManager()
                        .statsManager()
                        .recordBingoProgress(
                                instance,
                                entry.getValue(),
                                scoring.completedLines(id),
                                scoring.completedCount(id),
                                scoring.firstClaimCount(id),
                                manifest.deck().base().size(),
                                observation.observedGameTick(),
                                observation.playerId());
        }
    }

    List<PointSubmission> seal(MatchEvent event) {
        var result = scoring.result();
        if (!result.resultHash().equals(event.attributes().get("resultHash"))
                || !Long.toString(result.finalSeq())
                        .equals(event.attributes().get("lastCompletionSeq")))
            throw new IllegalStateException(
                    "Worker/Core Bingo result mismatch for " + manifest.matchId());
        if (sealed == null) sealed = List.copyOf(awards);
        return sealed;
    }

    void recordDailyWinner() {
        if (manifest.runMode() != MatchRunMode.DAILY) return;
        Integer winner = scoring.result().winnerTeamId();
        plugin.getDailyManager()
                .statsManager()
                .recordBingoWinner(instance, winner == null ? null : teams.get(winner));
    }
}

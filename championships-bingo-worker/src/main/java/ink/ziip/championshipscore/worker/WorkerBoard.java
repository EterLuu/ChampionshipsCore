package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.BingoBoard;
import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.bingo.engine.ScoringDecision;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.CompletionObservation;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;

import java.util.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Serializes objective replacement, scoring, and immutable card views for region and map threads.
 */
final class WorkerBoard {
    record View(
            List<BingoTaskSpec> tasks,
            Set<Integer> own,
            Map<Integer, List<Integer>> claims,
            Map<Integer, List<WorkerTaskCompletion>> details,
            Set<Integer> hidden,
            Set<Integer> locked,
            int[] order) {}

    record Update(BingoBoard.Change change, WorkerObjectives replacement) {}

    record Completion(ScoringDecision decision, BingoBoard.End end) {}

    private final MatchManifest manifest;
    private final Map<Integer, TeamSnapshot> teams;
    private final BingoScoringEngine scoring;
    private final BingoBoard board;
    private final Map<Integer, List<WorkerTaskCompletion>> completionsByCell = new HashMap<>();
    private volatile WorkerObjectives objectives;
    private Integer wonByRule;
    private volatile WorkerOutcome outcome;
    private final Map<UUID, WorkerObjectives> differentialObjectives = new HashMap<>();

    WorkerBoard(MatchManifest manifest) {
        this.manifest = manifest;
        this.teams = manifest.teamsById();
        scoring = new BingoScoringEngine(manifest);
        board = scoring.liveBoard(manifest.cardSeed(), id -> id);
        objectives = new WorkerObjectives(manifest.deck().base());
        manifest.deck()
                .players()
                .forEach(
                        (id, tasks) -> differentialObjectives.put(id, new WorkerObjectives(tasks)));
    }

    WorkerObjectives objectivesFor(UUID player) {
        return differentialObjectives.getOrDefault(player, objectives);
    }

    boolean canAttempt(int team, int cell) {
        return board.canAttempt(team, cell);
    }

    synchronized Optional<Completion> complete(
            PlayerSnapshot player, int cell, WorkerObjectives observed, long tick) {
        if (outcome != null || observed != objectivesFor(player.uuid())) return Optional.empty();
        var accepted = board.complete(board.revision(), player.teamId(), player.uuid(), cell, tick);
        if (accepted.isEmpty()) return Optional.empty();
        var decision = accepted.orElseThrow();
        if (board.end() == BingoBoard.End.WIN) wonByRule = player.teamId();
        recordTaskCompletion(player, decision.observation());
        return Optional.of(new Completion(decision, board.end()));
    }

    synchronized Optional<Update> advance() {
        if (outcome != null) return Optional.empty();
        var batches = manifest.deck().variations();
        boolean variation = manifest.scoring().variant().remix() == BingoRemix.VARIATION;
        if (variation && board.revision() >= batches.size()) return Optional.empty();
        var change = board.advance();
        if (change.cells().isEmpty()) return Optional.empty();
        WorkerObjectives replacement = null;
        if (variation) {
            var changed = new ArrayList<>(objectives.tasks());
            var batch = batches.get(change.revision() - 1);
            for (int i = 0; i < change.cells().size(); i++) {
                var source = batch.get(i);
                int cell = change.cells().get(i);
                changed.set(
                        cell,
                        new BingoTaskSpec(
                                cell,
                                source.taskId() + "#v" + change.revision(),
                                source.taskType(),
                                source.attributes()));
            }
            objectives = replacement = objectives.nextLayout(changed);
        }
        return Optional.of(new Update(change, replacement));
    }

    BingoResult result() {
        var frozen = outcome;
        return frozen == null ? scoring.result() : frozen.result();
    }

    synchronized WorkerOutcome finish(String reason) {
        if (outcome == null)
            outcome = WorkerOutcome.decide(scoring.result(), teams, wonByRule, reason);
        return outcome;
    }

    synchronized Integer winnerTeamId() {
        if (outcome == null) return wonByRule;
        return outcome.winner() == null ? null : outcome.winner().id();
    }

    synchronized View view(Integer team, UUID player) {
        var own = new HashSet<Integer>();
        if (team != null) for (int cell : scoring.completedIndices(team)) own.add(cell);
        Map<Integer, List<Integer>> claims = new HashMap<>();
        Map<Integer, List<WorkerTaskCompletion>> details = new HashMap<>();
        completionsByCell.forEach(
                (cell, values) -> {
                    claims.put(cell, values.stream().map(WorkerTaskCompletion::teamId).toList());
                    details.put(cell, List.copyOf(values));
                });
        var tasks =
                player != null
                        ? objectivesFor(player).tasks()
                        : team != null
                                ? manifest.deck().teams().getOrDefault(team, objectives.tasks())
                                : objectives.tasks();
        return new View(
                tasks,
                Set.copyOf(own),
                Map.copyOf(claims),
                Map.copyOf(details),
                board.hidden(),
                board.locked(),
                team == null ? null : board.displayOrder(team));
    }

    private void recordTaskCompletion(PlayerSnapshot player, CompletionObservation observation) {
        var identity =
                BingoTaskItems.playerName(
                        BingoTaskPresentation.from(manifest.runtimeRules().presentation()),
                        player.username(),
                        LegacyText.component(
                                teams.get(player.teamId()).name(),
                                teamColor(teams.get(player.teamId()))));
        var completion =
                new WorkerTaskCompletion(
                        player.teamId(),
                        player.uuid(),
                        identity,
                        observation.observedGameTick() / 20);
        completionsByCell
                .computeIfAbsent(observation.cellIndex(), ignored -> new ArrayList<>())
                .add(completion);
        if (manifest.scoring().variant().remix() == BingoRemix.COOP) {
            for (TeamSnapshot creditedTeam : manifest.teams()) {
                int teamId = creditedTeam.id();
                var completed = completionsByCell.get(observation.cellIndex());
                if (completed.stream().noneMatch(value -> value.teamId() == teamId))
                    completed.add(
                            new WorkerTaskCompletion(
                                    teamId,
                                    completion.playerId(),
                                    completion.playerName(),
                                    completion.seconds()));
            }
        }
    }
}

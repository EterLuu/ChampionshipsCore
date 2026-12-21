package ink.ziip.championshipscore.worker.runtime.bingo;

import static ink.ziip.championshipscore.worker.presentation.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.BingoBoard;
import ink.ziip.championshipscore.bingo.engine.BingoResult;
import ink.ziip.championshipscore.bingo.engine.BingoScoringEngine;
import ink.ziip.championshipscore.bingo.engine.ScoringDecision;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.CompletionObservation;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.shared.presentation.BingoCardPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.worker.presentation.WorkerTheme;

import net.kyori.adventure.text.Component;

import java.util.*;

/**
 * Serializes objective replacement, scoring, and immutable card views for region and map threads.
 */
public final class WorkerBoard {
    public record View(
            long revision,
            List<WorkerTaskDisplay> tasks,
            BingoTaskPresentation theme,
            BingoCardPresentation menu,
            Map<Integer, List<WorkerTaskCompletion>> details,
            Set<Integer> hidden,
            Set<Integer> locked,
            List<Integer> order,
            Integer winner,
            boolean finished,
            boolean wonByLines) {
        public int cellAt(int slot) {
            return order.isEmpty() ? slot : order.get(slot);
        }

        public List<WorkerTaskCompletion> claims(int cell) {
            return details.getOrDefault(cell, List.of());
        }

        boolean completed(int cell, int team) {
            for (var claim : claims(cell)) if (claim.teamId() == team) return true;
            return false;
        }
    }

    record Update(BingoBoard.Change change, WorkerObjectives replacement) {}

    record Completion(ScoringDecision decision, BingoBoard.End end, Component taskName) {}

    private final MatchManifest manifest;
    private final Map<Integer, TeamSnapshot> teams;
    private final BingoScoringEngine scoring;
    private final Map<UUID, Integer> awarded = new HashMap<>();

    public record SidebarSnapshot(BingoResult result, Map<UUID, Integer> points) {}

    public synchronized SidebarSnapshot sidebarSnapshot() {
        return new SidebarSnapshot(result(), Map.copyOf(awarded));
    }

    private final BingoTaskPresentation taskTheme;
    private final BingoCardPresentation menu;
    // Specs are immutable members of this manifest. Reindexing a variation reuses its face.
    private final Map<BingoTaskSpec, WorkerTaskDisplay> displays = new IdentityHashMap<>();
    private final BingoBoard board;
    private final Map<Integer, List<WorkerTaskCompletion>> completionsByCell = new HashMap<>();
    private volatile WorkerObjectives objectives;
    private volatile WorkerOutcome outcome;
    private final Map<UUID, WorkerObjectives> differentialObjectives = new HashMap<>();

    public WorkerBoard(MatchManifest manifest) {
        this.manifest = manifest;
        this.teams = manifest.teamsById();
        manifest.deck()
                .layouts()
                .flatMap(List::stream)
                .forEach(task -> displays.computeIfAbsent(task, WorkerTaskDisplay::from));
        var presentation = WorkerTheme.templates(manifest.runtimeRules().presentation());
        taskTheme = BingoTaskPresentation.from(presentation);
        menu = BingoCardPresentation.from(presentation);
        scoring = new BingoScoringEngine(manifest);
        board = scoring.liveBoard(manifest.cardSeed(), id -> id);
        objectives = new WorkerObjectives(manifest.deck().base());
        manifest.deck()
                .players()
                .forEach(
                        (id, tasks) -> differentialObjectives.put(id, new WorkerObjectives(tasks)));
    }

    public BingoCardPresentation menu() {
        return menu;
    }

    public BingoTaskPresentation theme() {
        return taskTheme;
    }

    public WorkerObjectives objectivesFor(UUID player) {
        return differentialObjectives.getOrDefault(player, objectives);
    }

    boolean hidden(int cell) {
        return board.hidden().contains(cell);
    }

    synchronized Component taskName(WorkerObjectives observed, int cell) {
        return displays.get(observed.tasks().get(cell)).text().name();
    }

    boolean canAttempt(int team, int cell) {
        return board.canAttempt(team, cell);
    }

    public synchronized Optional<Completion> complete(
            PlayerSnapshot player, int cell, WorkerObjectives observed, long tick) {
        if (outcome != null || observed != objectivesFor(player.uuid())) return Optional.empty();
        var accepted = board.complete(board.revision(), player.teamId(), player.uuid(), cell, tick);
        if (accepted.isEmpty()) return Optional.empty();
        var decision = accepted.orElseThrow();
        for (var award : decision.awards())
            awarded.merge(award.playerId(), award.points(), Integer::sum);
        recordTaskCompletion(player, decision.observation());
        var name = taskName(observed, cell);
        return Optional.of(new Completion(decision, board.end(), name));
    }

    public synchronized Optional<Update> advance() {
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
                var replacementTask =
                        new BingoTaskSpec(
                                cell,
                                source.taskId() + "#v" + change.revision(),
                                source.taskType(),
                                source.attributes());
                changed.set(cell, replacementTask);
                displays.put(replacementTask, displays.get(source));
            }
            objectives = replacement = objectives.nextLayout(changed);
        }
        return Optional.of(new Update(change, replacement));
    }

    public BingoResult result() {
        var frozen = outcome;
        return frozen == null ? scoring.result() : frozen.result();
    }

    public synchronized WorkerOutcome finish(String reason) {
        if (outcome == null) outcome = WorkerOutcome.decide(board.finish(), teams, reason);
        return outcome;
    }

    /** A cache hit allocates no task, claim, menu or layout snapshots. */
    synchronized View viewIfChanged(Integer team, UUID player, long revision) {
        if (revision == board.displayRevision()) return null;
        return view(team, player);
    }

    public synchronized View view(Integer team, UUID player) {
        int[] order = team == null ? null : board.displayOrder(team);
        var tasks =
                player != null
                        ? objectivesFor(player).tasks()
                        : team != null
                                ? manifest.deck().teams().getOrDefault(team, objectives.tasks())
                                : objectives.tasks();
        return new View(
                board.displayRevision(),
                tasks.stream().map(displays::get).toList(),
                taskTheme,
                menu,
                Map.copyOf(completionsByCell),
                board.hidden(),
                board.locked(),
                order == null ? List.of() : Arrays.stream(order).boxed().toList(),
                outcome == null || outcome.winner() == null ? null : outcome.winner().id(),
                board.finished(),
                board.wonByLines());
    }

    private void recordTaskCompletion(PlayerSnapshot player, CompletionObservation observation) {
        var identity =
                BingoTaskItems.playerName(
                        taskTheme,
                        player.username(),
                        Component.text(
                                teams.get(player.teamId()).name(),
                                teamColor(teams.get(player.teamId()))));
        var completion =
                new WorkerTaskCompletion(
                        player.teamId(),
                        player.uuid(),
                        identity,
                        observation.observedGameTick() / 20);
        int cell = observation.cellIndex();
        var completed = new ArrayList<>(completionsByCell.getOrDefault(cell, List.of()));
        completed.add(completion);
        for (int teamId : scoring.creditedTeams(player.teamId())) {
            if (teamId != player.teamId())
                completed.add(
                        new WorkerTaskCompletion(
                                teamId,
                                completion.playerId(),
                                completion.playerName(),
                                completion.seconds()));
        }
        completionsByCell.put(cell, List.copyOf(completed));
    }
}

package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoPermanentEffectService;
import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.BingoMilestones;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoBlockActions;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.presentation.WorkerResultDisplay;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

import java.util.List;
import java.util.UUID;

public final class WorkerProgress {
    private final WorkerMatchSession session;
    private final WorkerBoard board;
    private volatile BingoBlockActions blocks;

    public BingoBlockActions blocks() {
        return blocks;
    }

    private final PlatformScheduler scheduler;
    private final List<PotionEffect> effects;

    public WorkerProgress(
            WorkerMatchSession session,
            WorkerBoard board,
            PlatformScheduler scheduler,
            List<PotionEffect> effects) {
        this.session = session;
        blocks = new BingoBlockActions(session.gameTime()::nanos);
        this.board = board;
        this.scheduler = scheduler;
        this.effects = effects;
    }

    public record Check(Player player, PlayerSnapshot member, WorkerObjectives objectives) {}

    public Check capture(Player player) {
        var id = player.getUniqueId();
        var member = session.participant(id);
        if (member == null || !session.isRunningPlayer(id)) return null;
        return new Check(player, member, board.objectivesFor(id));
    }

    public boolean current(Check check) {
        if (check == null) return false;
        UUID id = check.member().uuid();
        if (!session.isRunningPlayer(id)
                || !session.current(check.member())
                || board.objectivesFor(id) != check.objectives()) return false;
        var online = session.onlinePlayer(id);
        // A callback from an old entity must never pause its replacement's first interval.
        if (online != null && online != check.player()) return false;
        if (online != null
                && online.isOnline()
                && session.placedInMatch(online, check.member())
                && !SpectatorStateService.isSpectatorMode(online.getGameMode())) return true;
        check.objectives().pauseElapsed(id);
        return false;
    }

    public void playerLeft(UUID id) {
        blocks.forget(id);
        board.objectivesFor(id).pauseElapsed(id);
    }

    public void prepare(Player player) {
        BingoPermanentEffectService.ensure(player, effects);
        board.objectivesFor(player.getUniqueId()).captureBaselines(player);
    }

    public void observe(Check check) {
        if (!current(check)) return;
        BingoPermanentEffectService.ensure(check.player(), effects);
        int team = check.member().teamId();
        for (int cell :
                check.objectives()
                        .matching(
                                check.player(),
                                index -> board.canAttempt(team, index),
                                step -> milestone(check, step))) acceptCompletion(check, cell);
    }

    public void advancement(Player player, org.bukkit.advancement.Advancement advancement) {
        var check = capture(player);
        if (!current(check)) return;
        for (int cell :
                check.objectives()
                        .matchingAdvancement(
                                advancement,
                                index -> board.canAttempt(check.member().teamId(), index)))
            acceptCompletion(check, cell);
        record(check, objectives -> objectives.recordAdvancement(player, advancement));
    }

    public void signal(Check check, String trigger, String param) {
        if (!current(check)) return;
        for (int cell :
                check.objectives()
                        .matchingEventSignal(
                                trigger,
                                param == null ? "" : param,
                                index -> board.canAttempt(check.member().teamId(), index)))
            acceptCompletion(check, cell);
    }

    public void count(Player player, String bucket) {
        record(capture(player), objectives -> objectives.recordCount(player, bucket));
    }

    public void distinct(Player player, String bucket, String value) {
        record(capture(player), objectives -> objectives.recordDistinct(player, bucket, value));
    }

    public void riding(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        var check = capture(player);
        if (!current(check)) return;
        // Statistics and distance are owned by this layout only. A late match is rechecked
        // against the live layout and player under the session lock before accepting the cell.
        for (int cell :
                check.objectives()
                        .riding(
                                player,
                                statistic,
                                centimeters,
                                source,
                                index -> board.canAttempt(check.member().teamId(), index)))
            acceptCompletion(check, cell);
    }

    private void record(Check check, java.util.function.Consumer<WorkerObjectives> update) {
        // Layouts share event counters. Validate and write under the same lock as a remix.
        synchronized (session) {
            if (!current(check)) return;
            update.accept(check.objectives());
        }
        if (!current(check)) return;
        int team = check.member().teamId();
        for (int cell :
                check.objectives()
                        .matchingEvents(
                                check.player(),
                                index -> board.canAttempt(team, index),
                                step -> milestone(check, step))) acceptCompletion(check, cell);
    }

    private void milestone(Check check, BingoMilestones.Step step) {
        // Still on the observing entity thread. Serialize with teammate completion and remix.
        synchronized (session) {
            if (!current(check)
                    || !board.canAttempt(check.member().teamId(), step.cell())
                    || board.hidden(step.cell())) return;
            BingoWorkerRuntime.of(session)
                    .milestone(
                            check.player(), step, board.taskName(check.objectives(), step.cell()));
        }
    }

    public void acceptCompletion(Check check, int cellIndex) {
        WorkerBoard.Completion completion;
        synchronized (session) {
            if (!current(check)) return;
            var clock = session.clock();
            long tick = clock.elapsedTicks();
            if (clock.expired(tick)) return;
            var accepted = board.complete(check.member(), cellIndex, check.objectives(), tick);
            if (accepted.isEmpty()) return;
            completion = accepted.orElseThrow();
            session.events().completion(completion.decision().observation());
        }
        var decision = completion.decision();
        var player = check.member();
        try {
            WorkerResultDisplay.completion(
                    session,
                    player,
                    completion.taskName(),
                    decision.cellPoints() + decision.linePointsPerMember(),
                    decision.linePointsPerMember() > 0);
            if (decision.linePointsPerMember() > 0) {
                WorkerResultDisplay.lineCompleted(session, player, decision.linePointsPerMember());
            }
            session.audience().requestSidebarUpdate();
        } finally {
            if (completion.end() != null) {
                String reason =
                        switch (completion.end()) {
                            case WIN -> "win-condition";
                            case CLAIMED -> "board-claimed";
                            case EXHAUSTED -> "finale-exhausted";
                        };
                scheduler.runGlobal(() -> session.round().finish(reason));
            }
        }
    }

    public void advanceRemix() {
        WorkerBoard.Update update;
        synchronized (session) {
            if (session.state() != MatchState.RUNNING) return;
            var next = board.advance();
            if (next.isEmpty()) return;
            update = next.orElseThrow();
            if (update.replacement() != null)
                blocks = new BingoBlockActions(session.gameTime()::nanos);
        }
        var replacement = update.replacement();
        if (replacement != null)
            session.audience()
                    .forEachOnlineParticipant(
                            (player, snapshot) -> {
                                if (snapshot.role() == ParticipantRole.PLAYER
                                        && session.isRunningPlayer(player.getUniqueId())
                                        && !SpectatorStateService.isSpectatorMode(
                                                player.getGameMode())
                                        && board.objectivesFor(snapshot.uuid()) == replacement)
                                    replacement.captureBaselines(player);
                            });
        String key =
                switch (session.manifest().scoring().variant().remix()) {
                    case BLIND -> "remix.blind-revealed";
                    case FINALE -> "remix.finale-locked";
                    case VARIATION -> "remix.variation-refreshed";
                    default -> throw new IllegalStateException("Unexpected remix");
                };
        session.audience()
                .forEachOnlineParticipant(
                        (player, snapshot) -> {
                            if (session.state() == MatchState.RUNNING) {
                                BingoWorkerRuntime.of(session).cards().push(player, snapshot);
                                player.sendMessage(session.audience().message(key));
                            }
                        });
        if (update.change().end() != null) session.round().finish("finale-exhausted");
    }
}

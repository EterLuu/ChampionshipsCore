package ink.ziip.championshipscore.worker;

import static ink.ziip.championshipscore.worker.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.bingo.engine.ScoringDecision;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoBlockActions;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoPermanentEffectService;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoRidingTravel;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.text.Component;

import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

import java.util.List;
import java.util.UUID;

final class WorkerProgress {
    private final WorkerMatchSession session;
    private final WorkerBoard board;
    private volatile BingoBlockActions blocks = new BingoBlockActions();

    BingoBlockActions blocks() {
        return blocks;
    }

    private final PlatformScheduler scheduler;
    private final List<PotionEffect> effects;

    WorkerProgress(
            WorkerMatchSession session,
            WorkerBoard board,
            PlatformScheduler scheduler,
            List<PotionEffect> effects) {
        this.session = session;
        this.board = board;
        this.scheduler = scheduler;
        this.effects = effects;
    }

    record Check(Player player, PlayerSnapshot member, WorkerObjectives objectives) {}

    Check capture(Player player) {
        var id = player.getUniqueId();
        var member = session.participant(id);
        if (member == null || !session.isRunningPlayer(id)) return null;
        return new Check(player, member, board.objectivesFor(id));
    }

    boolean current(Check check) {
        if (check == null) return false;
        UUID id = check.member().uuid();
        if (!session.isRunningPlayer(id)
                || !session.current(check.member())
                || board.objectivesFor(id) != check.objectives()) return false;
        var online = session.onlinePlayer(id);
        // A callback from an old entity must never pause its replacement's first interval.
        if (online != null && online != check.player()) return false;
        if (online != null && online.isOnline() && online.getGameMode() != GameMode.SPECTATOR)
            return true;
        check.objectives().pauseElapsed(id);
        return false;
    }

    void playerLeft(UUID id) {
        blocks.forget(id);
        board.objectivesFor(id).pauseElapsed(id);
    }

    void prepare(Player player) {
        BingoPermanentEffectService.ensure(player, effects);
        board.objectivesFor(player.getUniqueId()).captureBaselines(player);
    }

    void observe(Check check) {
        if (!current(check)) return;
        BingoPermanentEffectService.ensure(check.player(), effects);
        int team = check.member().teamId();
        for (int cell :
                check.objectives().matching(check.player(), index -> board.canAttempt(team, index)))
            acceptCompletion(check, cell);
    }

    void advancement(Player player, org.bukkit.advancement.Advancement advancement) {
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

    void signal(Check check, String trigger, String param) {
        if (!current(check)) return;
        for (int cell :
                check.objectives()
                        .matchingEventSignal(
                                check.player(),
                                trigger,
                                param == null ? "" : param,
                                index -> board.canAttempt(check.member().teamId(), index)))
            acceptCompletion(check, cell);
    }

    void count(Player player, String bucket) {
        record(capture(player), objectives -> objectives.recordCount(player, bucket));
    }

    void distinct(Player player, String bucket, String value) {
        record(capture(player), objectives -> objectives.recordDistinct(player, bucket, value));
    }

    void riding(
            Player player,
            org.bukkit.Statistic statistic,
            double centimeters,
            BingoRidingTravel.Source source) {
        record(
                capture(player),
                objectives ->
                        objectives.recordRidingMovement(player, statistic, centimeters, source));
    }

    private void record(Check check, java.util.function.Consumer<WorkerObjectives> update) {
        // Layouts share event counters. Validate and write under the same lock as a remix.
        synchronized (session) {
            if (!current(check)) return;
            update.accept(check.objectives());
        }
        observe(check);
    }

    void acceptCompletion(Check check, int cellIndex) {
        WorkerBoard.Completion completion;
        synchronized (session) {
            if (!current(check)) return;
            var clock = session.clock();
            long tick = clock.elapsedTicks();
            if (clock.expired(tick)) return;
            var accepted = board.complete(check.member(), cellIndex, check.objectives(), tick);
            if (accepted.isEmpty()) return;
            completion = accepted.orElseThrow();
            session.events().completion(completion);
        }
        var decision = completion.decision();
        var player = check.member();
        var observed = check.objectives();
        try {
            announce(player, cellIndex, observed, decision);
        } finally {
            if (completion.end() != null) {
                String reason =
                        switch (completion.end()) {
                            case WIN -> "win-condition";
                            case CLAIMED -> "board-claimed";
                            case EXHAUSTED -> "finale-exhausted";
                        };
                scheduler.runGlobal(() -> session.finish(reason));
            }
        }
    }

    private void announce(
            PlayerSnapshot player,
            int cellIndex,
            WorkerObjectives observed,
            ScoringDecision decision) {
        Component completion =
                session.message(
                        "bingo.task-completed",
                        "%points%",
                        Integer.toString(decision.cellPoints() + decision.linePointsPerMember()));
        TeamSnapshot team = session.manifest().teamsById().get(player.teamId());
        Component playerName = Component.text(player.username(), teamColor(team));
        Component taskName = WorkerMenuService.displayName(observed.tasks().get(cellIndex));
        completion =
                completion
                        .replaceText(
                                builder -> builder.matchLiteral("%player%").replacement(playerName))
                        .replaceText(
                                builder -> builder.matchLiteral("%task%").replacement(taskName));
        Component finalCompletion = completion;
        session.forEachOnlineParticipant(
                (audience, participant) -> {
                    if (session.state() != MatchState.RUNNING) return;
                    audience.sendMessage(finalCompletion);
                    if (participant.role() == ParticipantRole.PLAYER
                            && player.teamId().equals(participant.teamId())) {
                        audience.sendActionBar(finalCompletion);
                        audience.playSound(
                                audience.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1F, 1.5F);
                    }
                });
        session.requestSidebarUpdate();
    }

    void advanceRemix() {
        WorkerBoard.Update update;
        synchronized (session) {
            if (session.state() != MatchState.RUNNING) return;
            var next = board.advance();
            if (next.isEmpty()) return;
            update = next.orElseThrow();
            if (update.replacement() != null) blocks = new BingoBlockActions();
        }
        var replacement = update.replacement();
        if (replacement != null)
            session.forEachOnlineParticipant(
                    (player, snapshot) -> {
                        if (snapshot.role() == ParticipantRole.PLAYER
                                && session.isRunningPlayer(player.getUniqueId())
                                && player.getGameMode() != GameMode.SPECTATOR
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
        session.forEachOnlineParticipant(
                (player, snapshot) -> {
                    if (session.state() == MatchState.RUNNING)
                        player.sendMessage(session.message(key));
                });
        if (update.change().end() != null) session.finish("finale-exhausted");
    }
}

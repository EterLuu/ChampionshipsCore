package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoFireworkSupply;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime;
import ink.ziip.championshipscore.worker.session.WorkerMatchClock;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.text.Component;

/** PVP grace, timed remixes, refills and countdown presentation are per Bingo round. */
final class BingoCountdown implements WorkerGameRuntime.Countdown {
    private final BingoWorkerRuntime game;
    private final WorkerMatchSession session;
    private final WorkerMatchClock clock;
    private final MatchManifest manifest;
    private final BingoFireworkSupply fireworkSupply = new BingoFireworkSupply();
    private volatile boolean pvpEnabled;

    BingoCountdown(
            BingoWorkerRuntime game,
            WorkerMatchSession session,
            WorkerMatchClock clock,
            MatchManifest manifest) {
        this.game = game;
        this.session = session;
        this.clock = clock;
        this.manifest = manifest;
    }

    public void schedule(
            PlatformScheduler scheduler, java.util.function.Consumer<ScheduledTask> schedule) {
        schedule.accept(
                scheduler.runGlobalLater(
                        () -> {
                            if (clock.running()) updateProtection(clock.elapsedTicks());
                        },
                        Math.max(1L, manifest.runtimeRules().start().pvpGraceSeconds() * 20L)));
        RemixSchedule.forRemix(manifest.scoring().variant().remix())
                .ifPresent(
                        timing ->
                                schedule.accept(
                                        scheduler.runGlobalTimer(
                                                () -> {
                                                    if (clock.running()
                                                            && !clock.expired(clock.elapsedTicks()))
                                                        game.progress().advanceRemix();
                                                },
                                                timing.delayTicks(),
                                                timing.periodTicks())));
    }

    private void updateProtection(long tick) {
        if (pvpEnabled
                || clock.expired(tick)
                || tick < manifest.runtimeRules().start().pvpGraceSeconds() * 20L) return;
        session.worlds().setPvp(true);
        pvpEnabled = true;
        session.audience()
                .forEachOnlineParticipant(
                        (player, role) -> {
                            if (clock.running())
                                game.progressStatus(
                                        player, session.audience().message("bingo.pvp-started"));
                        });
    }

    public void tick(long tick) {
        updateProtection(tick);
        int elapsed = (int) (tick / 20L);
        int remaining = manifest.durationSeconds() - elapsed;
        if (manifest.runMode() != MatchRunMode.DAILY && fireworkSupply.shouldRefill(elapsed)) {
            session.audience()
                    .forEachOnlineParticipant(
                            (player, snapshot) -> {
                                if (clock.running() && snapshot.role() == ParticipantRole.PLAYER)
                                    BingoFireworkSupply.give(player);
                            });
        }
        int graceRemaining =
                Math.max(0, manifest.runtimeRules().start().pvpGraceSeconds() - elapsed);
        Component title =
                WorkerPresentationService.timerTitle(
                        manifest.runtimeRules().presentation(),
                        pvpEnabled,
                        remaining,
                        graceRemaining);
        clock.show(title, remaining, manifest.durationSeconds());
        // The boss bar carries the grace clock; only the last moments interrupt.
        if (!pvpEnabled && graceRemaining >= 1 && graceRemaining <= 3) {
            Component warning =
                    session.audience()
                            .message(
                                    "bingo.pvp-countdown",
                                    "%time%",
                                    Integer.toString(graceRemaining));
            session.audience()
                    .forEachOnlineParticipant(
                            (player, role) -> {
                                if (clock.running() && !pvpEnabled)
                                    game.progressStatus(player, warning);
                            });
        }
    }
}

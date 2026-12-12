package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoFireworkSupply;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.RemixSchedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * One match's global tasks and countdown bar. Queued work must outlive neither the phase nor the
 * match.
 */
final class WorkerMatchClock implements AutoCloseable {

    private final WorkerMatchSession session;
    private final PlatformScheduler scheduler;
    private final MatchManifest manifest;
    private final LongSupplier nanos;
    private final List<ScheduledTask> tasks = new ArrayList<>();
    private final BingoFireworkSupply fireworkSupply = new BingoFireworkSupply();
    private volatile long started;
    private volatile boolean pvpEnabled;
    private volatile boolean closed;
    private boolean scheduled;
    private volatile BossBar timerBossBar;

    WorkerMatchClock(
            WorkerMatchSession session,
            PlatformScheduler scheduler,
            MatchManifest manifest,
            LongSupplier nanos) {
        this.session = session;
        this.scheduler = scheduler;
        this.manifest = manifest;
        this.nanos = nanos;
    }

    synchronized void countdown() {
        if (closed || !tasks.isEmpty()) return;
        tasks.add(
                scheduler.runGlobalTimer(
                        () -> {
                            if (active()) session.heartbeat();
                        },
                        100L,
                        100L));
        tasks.add(
                scheduler.runGlobalTimer(
                        () -> {
                            if (active()) session.syncSpectators();
                        },
                        20L,
                        20L));
    }

    private boolean active() {
        return !closed
                && switch (session.state()) {
                    case COUNTDOWN, RUNNING -> true;
                    default -> false;
                };
    }

    private boolean running() {
        return !closed && session.state() == MatchState.RUNNING;
    }

    void markStarted() {
        started = nanos.getAsLong();
    }

    synchronized void start() {
        if (!running() || scheduled) return;
        scheduled = true;
        tasks.add(
                scheduler.runGlobalLater(
                        () -> {
                            if (running() && expired(elapsedTicks())) session.finish("timer");
                        },
                        manifest.durationSeconds() * 20L));
        tasks.add(scheduler.runGlobalTimer(this::tick, 1L, 20L));
        tasks.add(
                scheduler.runGlobalLater(
                        () -> {
                            if (running()) updateProtection(elapsedTicks());
                        },
                        Math.max(1L, manifest.runtimeRules().start().pvpGraceSeconds() * 20L)));
        RemixSchedule.forRemix(manifest.scoring().variant().remix())
                .ifPresent(
                        timing ->
                                tasks.add(
                                        scheduler.runGlobalTimer(
                                                () -> {
                                                    if (running() && !expired(elapsedTicks()))
                                                        session.progress().advanceRemix();
                                                },
                                                timing.delayTicks(),
                                                timing.periodTicks())));
    }

    private void updateProtection(long tick) {
        if (pvpEnabled
                || expired(tick)
                || tick < manifest.runtimeRules().start().pvpGraceSeconds() * 20L) return;
        session.worlds().setPvp(true);
        pvpEnabled = true;
        session.forEachOnlineParticipant(
                (player, role) -> {
                    if (running()) player.sendActionBar(session.message("bingo.pvp-started"));
                });
    }

    long elapsedTicks() {
        return Math.max(0L, (nanos.getAsLong() - started) / 50_000_000L);
    }

    boolean expired(long tick) {
        return tick >= manifest.durationSeconds() * 20L;
    }

    BossBar bar() {
        return timerBossBar;
    }

    void restore(Player player) {
        BossBar bar = timerBossBar;
        if (bar != null && !closed) player.showBossBar(bar);
    }

    void tick() {
        if (!running()) return;
        // Global ticks can lag behind the monotonic clock used for scores and the timer bar.
        long tick = elapsedTicks();
        if (expired(tick)) {
            session.finish("timer");
            return;
        }
        updateProtection(tick);
        int elapsed = (int) (tick / 20L);
        int remaining = manifest.durationSeconds() - elapsed;
        if (manifest.runMode() != MatchRunMode.DAILY && fireworkSupply.shouldRefill(elapsed)) {
            session.forEachOnlineParticipant(
                    (player, snapshot) -> {
                        if (running() && snapshot.role() == ParticipantRole.PLAYER)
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
        show(title, remaining, manifest.durationSeconds());
        if (!pvpEnabled && graceRemaining >= 1 && graceRemaining <= 10) {
            Component warning =
                    session.message(
                            "bingo.pvp-countdown", "%time%", Integer.toString(graceRemaining));
            session.forEachOnlineParticipant(
                    (player, role) -> {
                        if (running() && !pvpEnabled) player.sendActionBar(warning);
                    });
        }
    }

    synchronized void show(Component title, int remaining, int duration) {
        if (closed) return;
        float progress = duration <= 0 ? 0F : Math.clamp(remaining / (float) duration, 0F, 1F);
        if (timerBossBar == null) {
            BossBar bar =
                    BossBar.bossBar(
                            title, progress, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            timerBossBar = bar;
            session.forEachOnlineParticipant(
                    (player, role) -> {
                        if (timerBossBar == bar) player.showBossBar(bar);
                    });
        } else {
            timerBossBar.name(title);
            timerBossBar.progress(progress);
        }
    }

    synchronized void hide() {
        BossBar bar = timerBossBar;
        timerBossBar = null;
        if (bar != null) session.hideBar(bar);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        for (var task : tasks) task.cancel();
        tasks.clear();
        hide();
    }
}

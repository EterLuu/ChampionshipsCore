package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime;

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
public final class WorkerMatchClock implements AutoCloseable {

    private final WorkerMatchSession session;
    private final PlatformScheduler scheduler;
    private final MatchManifest manifest;
    private final LongSupplier nanos;
    private final List<ScheduledTask> tasks = new ArrayList<>();
    private volatile long started;
    private final WorkerGameRuntime.Countdown countdown;
    private volatile boolean closed;
    private boolean scheduled;
    private volatile BossBar timerBossBar;

    public WorkerMatchClock(
            WorkerMatchSession session,
            PlatformScheduler scheduler,
            MatchManifest manifest,
            LongSupplier nanos) {
        this.session = session;
        this.scheduler = scheduler;
        this.manifest = manifest;
        this.nanos = nanos;
        countdown = elapsed() ? null : session.runtime().countdown(session, this, manifest);
    }

    synchronized void countdown() {
        if (closed || !tasks.isEmpty()) return;
        tasks.add(
                scheduler.runGlobalTimer(
                        () -> {
                            if (active()) session.audience().heartbeat();
                        },
                        100L,
                        100L));
    }

    private boolean active() {
        return !closed
                && switch (session.state()) {
                    case COUNTDOWN, RUNNING -> true;
                    default -> false;
                };
    }

    public boolean running() {
        return !closed && session.state() == MatchState.RUNNING;
    }

    void markStarted() {
        started = nanos.getAsLong();
    }

    synchronized void start() {
        if (!running() || scheduled) return;
        scheduled = true;
        if (elapsed()) {
            tasks.add(scheduler.runGlobalTimer(this::tick, 1L, 20L));
            return;
        }
        tasks.add(
                scheduler.runGlobalLater(
                        () -> {
                            if (running() && expired(elapsedTicks()))
                                session.round().finish("timer");
                        },
                        manifest.durationSeconds() * 20L));
        tasks.add(scheduler.runGlobalTimer(this::tick, 1L, 20L));
        countdown.schedule(scheduler, tasks::add);
    }

    public long elapsedTicks() {
        return Math.max(0L, (nanos.getAsLong() - started) / 50_000_000L);
    }

    private boolean elapsed() {
        return manifest.clockPolicy() == ink.ziip.championshipscore.protocol.ClockPolicy.ELAPSED;
    }

    public static String elapsedText(long seconds) {
        return String.format(
                java.util.Locale.ROOT,
                "%02d:%02d:%02d",
                seconds / 3600,
                seconds / 60 % 60,
                seconds % 60);
    }

    public boolean expired(long tick) {
        return !elapsed() && tick >= manifest.durationSeconds() * 20L;
    }

    BossBar bar() {
        return timerBossBar;
    }

    public void restore(Player player) {
        BossBar bar = timerBossBar;
        if (bar != null && !closed) player.showBossBar(bar);
    }

    void tick() {
        if (!running()) return;
        // Global ticks can lag behind the monotonic clock used for scores and the timer bar.
        long tick = elapsedTicks();
        if (elapsed()) {
            var title = Component.text(elapsedText(tick / 20L));
            show(title, 1, 1);
            session.runtime().tick(session, title);
            return;
        }
        if (expired(tick)) {
            session.round().finish("timer");
            return;
        }
        countdown.tick(tick);
    }

    public synchronized void show(Component title, int remaining, int duration) {
        if (closed) return;
        float progress = duration <= 0 ? 0F : Math.clamp(remaining / (float) duration, 0F, 1F);
        if (timerBossBar == null) {
            BossBar bar =
                    BossBar.bossBar(
                            title, progress, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            timerBossBar = bar;
            session.audience()
                    .forEachOnlineParticipant(
                            (player, role) -> {
                                if (timerBossBar == bar) player.showBossBar(bar);
                            });
        } else {
            timerBossBar.name(title);
            timerBossBar.progress(progress);
        }
    }

    public synchronized void hide() {
        BossBar bar = timerBossBar;
        timerBossBar = null;
        if (bar != null) session.audience().hideBar(bar);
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

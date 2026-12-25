package ink.ziip.championshipscore.worker.preparation;

import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;

/**
 * Owns preparation callbacks, while the session remains the authority for match state and roles.
 */
public final class WorkerPreparation implements AutoCloseable {
    private static final long OPERATION_TIMEOUT_TICKS = 60L * 20L;

    interface Host {
        boolean valid();

        Runnable later(Runnable action, long ticks);

        void execute(Runnable action);

        void introduction(BooleanSupplier current);

        void introductionTick(int elapsed, BooleanSupplier current);

        void preparation(BooleanSupplier current);

        void preparationTick(int remaining, BooleanSupplier current);

        CompletionStage<Void> findTeamSpawns();

        CompletionStage<Void> scatter(BooleanSupplier current);

        void countdown(int remaining, BooleanSupplier current);

        void hideTimer();

        void start();

        void failed(String reason, Throwable failure);
    }

    private enum Phase {
        INTRODUCTION,
        PREPARATION,
        FINDING_SPAWNS,
        PLACING,
        COUNTDOWN
    }

    private final Host host;
    private volatile Run active;
    private volatile boolean closed;
    private final int introductionSeconds;
    private final int preparationSeconds;
    private final int countdownSeconds;

    public WorkerPreparation(
            Host host, int introductionSeconds, int preparationSeconds, int countdownSeconds) {
        this.host = host;
        this.introductionSeconds = Math.max(0, introductionSeconds);
        this.preparationSeconds = Math.max(0, preparationSeconds);
        this.countdownSeconds = Math.max(0, countdownSeconds);
    }

    public void start(boolean introduction) {
        if (closed || active != null || !host.valid()) return;
        Run run = new Run();
        active = run;
        perform(
                run,
                () -> {
                    if (introduction) {
                        run.phase = Phase.INTRODUCTION;
                        host.introduction(current(run));
                        if (valid(run)) introductionTick(run, 0);
                    } else prepare(run);
                });
    }

    public boolean introducing() {
        Run run = active;
        return run != null && run.phase == Phase.INTRODUCTION;
    }

    // A returning connection waits at spawn while terrain is being resolved. Only the
    // global continuation may release the roster for placement.
    public boolean readyForPlacement() {
        Run run = active;
        return run != null && (run.phase == Phase.PLACING || run.phase == Phase.COUNTDOWN);
    }

    private boolean valid(Run run) {
        return active == run && !closed && host.valid();
    }

    private BooleanSupplier current(Run run) {
        Phase phase = run.phase;
        return () -> valid(run) && run.phase == phase;
    }

    private void introductionTick(Run run, int elapsed) {
        host.introductionTick(elapsed, current(run));
        if (!valid(run)) return;
        if (elapsed >= introductionSeconds) {
            host.hideTimer();
            prepare(run);
        } else later(run, () -> introductionTick(run, elapsed + 1));
    }

    private void prepare(Run run) {
        if (!valid(run)) return;
        run.phase = Phase.PREPARATION;
        host.preparation(current(run));
        if (valid(run)) preparationTick(run, preparationSeconds);
    }

    private void preparationTick(Run run, int remaining) {
        if (remaining > 0) {
            host.preparationTick(remaining, current(run));
            if (valid(run)) later(run, () -> preparationTick(run, remaining - 1));
            return;
        }
        host.hideTimer();
        run.phase = Phase.FINDING_SPAWNS;
        await(run, "team-scatter-prepare-failed", host::findTeamSpawns, () -> scatter(run));
    }

    private void scatter(Run run) {
        run.phase = Phase.PLACING;
        await(
                run,
                "team-scatter-teleport-failed",
                () -> host.scatter(current(run)),
                () -> {
                    run.phase = Phase.COUNTDOWN;
                    countdown(run, countdownSeconds);
                });
    }

    private void countdown(Run run, int remaining) {
        if (remaining <= 0) {
            host.start();
            if (active == run) active = null;
        } else {
            host.countdown(remaining, current(run));
            if (valid(run)) later(run, () -> countdown(run, remaining - 1));
        }
    }

    private void later(Run run, Runnable action) {
        long sequence = ++run.sequence;
        Runnable cancel =
                host.later(
                        () -> {
                            if (!valid(run) || run.sequence != sequence) return;
                            run.cancel = null;
                            perform(run, action);
                        },
                        20L);
        if (valid(run) && run.sequence == sequence) run.cancel = cancel;
        else cancel.run();
    }

    private void await(
            Run run,
            String reason,
            java.util.function.Supplier<CompletionStage<Void>> operation,
            Runnable next) {
        if (!valid(run)) return;
        long sequence = ++run.sequence;
        try {
            run.cancel =
                    host.later(
                            () -> {
                                if (valid(run) && run.sequence == sequence)
                                    fail(
                                            run,
                                            reason,
                                            new java.util.concurrent.TimeoutException(
                                                    "Bingo preparation made no progress for 60"
                                                            + " seconds"));
                            },
                            OPERATION_TIMEOUT_TICKS);
            operation
                    .get()
                    .whenComplete(
                            (unused, failure) -> {
                                if (!valid(run) || run.sequence != sequence) return;
                                try {
                                    host.execute(
                                            () -> {
                                                if (!valid(run) || run.sequence != sequence) return;
                                                // Duplicate callbacks cannot advance the same stage
                                                // twice.
                                                run.sequence++;
                                                run.cancel.run();
                                                run.cancel = null;
                                                if (failure != null) fail(run, reason, failure);
                                                else perform(run, next);
                                            });
                                } catch (RuntimeException failureToSchedule) {
                                    // The global watchdog owns failure cleanup. During disable
                                    // the session owner closes it instead.
                                    java.util.logging.Logger.getLogger(
                                                    WorkerPreparation.class.getName())
                                            .log(
                                                    java.util.logging.Level.WARNING,
                                                    "Preparation continuation rejected",
                                                    failureToSchedule);
                                }
                            });
        } catch (RuntimeException failure) {
            fail(run, reason, failure);
        }
    }

    private void perform(Run run, Runnable action) {
        if (!valid(run)) return;
        try {
            action.run();
        } catch (RuntimeException failure) {
            fail(run, "preparation-failed", failure);
        }
    }

    private void fail(Run run, String reason, Throwable failure) {
        if (active != run) return;
        active = null;
        if (run.cancel != null) run.cancel.run();
        host.failed(reason, failure);
    }

    @Override
    public void close() {
        closed = true;
        Run run = active;
        active = null;
        if (run != null && run.cancel != null) run.cancel.run();
    }

    private static final class Run {
        private volatile Phase phase;
        private volatile Runnable cancel;
        private volatile long sequence;
    }
}

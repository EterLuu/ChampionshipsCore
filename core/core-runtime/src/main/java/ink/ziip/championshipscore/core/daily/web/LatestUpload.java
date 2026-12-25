package ink.ziip.championshipscore.core.daily.web;

import java.util.concurrent.Executor;

/** Every snapshot covers the entire leaderboard. Keep only the latest successor. */
final class LatestUpload {
    private Runnable pending;
    private boolean running;

    synchronized void offer(Executor executor, Runnable work) {
        pending = work;
        if (running) return;
        running = true;
        try {
            executor.execute(() -> drain(executor));
        } catch (RuntimeException failure) {
            running = false;
            throw failure;
        }
    }

    private void drain(Executor executor) {
        try {
            while (true) {
                Runnable task;
                synchronized (this) {
                    task = pending;
                    pending = null;
                }
                if (task == null) return;
                task.run();
            }
        } finally {
            synchronized (this) {
                running = false;
                if (pending != null) offer(executor, pending);
            }
        }
    }
}

package ink.ziip.championshipscore.redis;

import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;

import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** One instance per consumer, so a healthy stream cannot reset another stream's outage. */
public final class RedisFailureLog implements Consumer<Throwable> {
    private final Logger logger;
    private final java.util.function.IntFunction<String> context;
    private int failures;

    public RedisFailureLog(Logger logger, String context) {
        this(logger, ignored -> context);
    }

    public RedisFailureLog(Logger logger, java.util.function.IntFunction<String> context) {
        this.logger = logger;
        this.context = context;
    }

    public static boolean transientFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof RedisCommandTimeoutException
                    || cause instanceof RedisConnectionException) return true;
        }
        return false;
    }

    @Override
    public synchronized void accept(Throwable error) {
        if (!transientFailure(error)) {
            logger.log(Level.SEVERE, context.apply(failures + 1) + " failure", error);
            return;
        }
        int count = ++failures;
        if (count <= 3 || count % 12 == 0)
            logger.log(
                    count < 3 ? Level.WARNING : Level.SEVERE,
                    context.apply(count)
                            + " consecutiveFailures="
                            + count
                            + " "
                            + error.toString().replaceAll("[\\r\\n]+", " "));
    }

    public synchronized void recovered() {
        if (failures > 0)
            logger.info(context.apply(0) + " recovered after " + failures + " failures");
        failures = 0;
    }
}

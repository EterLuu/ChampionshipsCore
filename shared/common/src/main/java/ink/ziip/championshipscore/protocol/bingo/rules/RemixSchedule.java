package ink.ziip.championshipscore.protocol.bingo.rules;

import java.util.Optional;

/** Both platforms schedule these rules in server ticks. */
public record RemixSchedule(long delayTicks, long periodTicks) {
    private static final long MINUTE = 60L * 20;

    public static int variationCount(int durationSeconds) {
        var schedule = forRemix(BingoRemix.VARIATION).orElseThrow();
        long remaining = durationSeconds * 20L - schedule.delayTicks();
        return remaining < 0 ? 0 : Math.toIntExact(1 + remaining / schedule.periodTicks());
    }

    public static Optional<RemixSchedule> forRemix(BingoRemix remix) {
        return switch (remix) {
            case BLIND -> Optional.of(new RemixSchedule(3 * MINUTE, MINUTE));
            case FINALE -> Optional.of(new RemixSchedule(5 * MINUTE, MINUTE));
            case VARIATION -> Optional.of(new RemixSchedule(4 * MINUTE, 4 * MINUTE));
            default -> Optional.empty();
        };
    }
}

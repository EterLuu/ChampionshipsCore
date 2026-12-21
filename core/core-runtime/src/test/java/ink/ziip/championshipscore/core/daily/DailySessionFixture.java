package ink.ziip.championshipscore.core.daily;

import static ink.ziip.championshipscore.support.TestObjects.field;

import ink.ziip.championshipscore.core.daily.stats.DailyStatsManager;

public final class DailySessionFixture {
    private DailySessionFixture() {}

    public static boolean register(DailyManager daily, DailySession session)
            throws ReflectiveOperationException {
        var sessions = (DailySessionRegistry) field(DailyManager.class, "sessions").get(daily);
        return sessions.register(session);
    }

    public static void recordMatch(
            DailyStatsManager manager,
            DailySession session,
            java.util.Map<java.util.UUID, Double> points) {
        manager.recordMatch(session, points);
    }
}

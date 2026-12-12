package ink.ziip.championshipscore.api.game.area.prepare;

import static ink.ziip.championshipscore.support.TestObjects.set;

import java.util.concurrent.ConcurrentHashMap;

public final class PrepareFixture {
    private PrepareFixture() {}

    public static void initialize(PrepareSessionManager manager)
            throws ReflectiveOperationException {
        set(manager, "sessions", new ConcurrentHashMap<>());
        set(manager, "mapLocks", new ConcurrentHashMap<>());
        set(manager, "writes", new PrepareWrites());
    }
}

package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.set;

import java.util.concurrent.ConcurrentHashMap;

public final class PrepareFixture {
    private PrepareFixture() {}

    public static PrepareSessionManager create() throws ReflectiveOperationException {

        var manager =
                ink.ziip.championshipscore.support.TestObjects.allocate(
                        PrepareSessionManager.class);
        set(manager, "mapLocks", new ConcurrentHashMap<>());
        set(manager, "writes", new PrepareWrites());
        return manager;
    }
}

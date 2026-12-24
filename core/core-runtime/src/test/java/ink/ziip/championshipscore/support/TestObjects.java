package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.RuntimePlugin;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

/** Builds isolated arena fixtures without starting a Bukkit plugin loader. */
public final class TestObjects {
    private TestObjects() {}

    public static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    public static void set(Object target, String name, Object value)
            throws ReflectiveOperationException {
        if (target instanceof RuntimePlugin plugin && !(plugin instanceof TestPlugin)) {
            try {
                field(plugin.getClass(), name).set(plugin, value);
                return;
            } catch (NoSuchFieldException serviceField) {
                target = field(plugin.getClass(), "services").get(plugin);
            }
        }
        if (target instanceof ink.ziip.championshipscore.api.team.TeamManager
                && name.equals("cachedTeams")) {
            var index =
                    new java.util.concurrent.ConcurrentHashMap<
                            java.util.UUID, ink.ziip.championshipscore.api.team.ChampionshipTeam>();
            for (var row : ((java.util.Map<?, ?>) value).values()) {
                var team = (ink.ziip.championshipscore.api.team.ChampionshipTeam) row;
                team.getMembers().forEach(id -> index.put(id, team));
            }
            field(target.getClass(), "formalTeamByPlayer").set(target, index);
        }
        field(target.getClass(), name).set(target, value);
    }

    public static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        T fixture = type.cast(unsafe.allocateInstance(type));
        if (fixture instanceof RuntimePlugin core && !(core instanceof TestPlugin)) {
            var services = field(type, "services");
            services.set(core, unsafe.allocateInstance(services.getType()));
        }
        if (fixture instanceof ink.ziip.championshipscore.core.game.slot.ArenaSlot<?> area)
            ink.ziip.championshipscore.core.game.instance.InstanceFixture.initialize(area);
        if (fixture instanceof ink.ziip.championshipscore.core.game.manager.GameManager games) {
            ink.ziip.championshipscore.core.game.manager.GameManagerFixture.initialize(games);
        }
        if (fixture instanceof ink.ziip.championshipscore.api.team.TeamManager) {
            for (var name : new String[] {"rosterEpoch", "rosterReads"})
                field(type, name).set(fixture, new java.util.concurrent.atomic.AtomicLong());
        }
        return fixture;
    }

    public static void gameMode(
            ink.ziip.championshipscore.core.game.slot.ArenaSlot<?> area,
            ink.ziip.championshipscore.spi.game.GameRunMode mode)
            throws ReflectiveOperationException {
        set(
                field(area.getClass(), "run").get(area),
                "context",
                ink.ziip.championshipscore.spi.game.GameExecutionContext.forRunMode(mode));
    }

    public static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

package ink.ziip.championshipscore.support;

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
        if (target instanceof ink.ziip.championshipscore.ChampionshipsCore plugin) {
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
        if (fixture instanceof ink.ziip.championshipscore.ChampionshipsCore core) {
            var services = field(type, "services");
            services.set(core, unsafe.allocateInstance(services.getType()));
        }
        if (fixture instanceof ink.ziip.championshipscore.api.game.instance.BaseGameInstance area)
            ink.ziip.championshipscore.api.game.instance.InstanceFixture.initialize(area);
        if (fixture instanceof ink.ziip.championshipscore.api.game.manager.GameManager games) {
            ink.ziip.championshipscore.api.game.manager.GameManagerFixture.initialize(games);
        }
        if (fixture
                instanceof
                ink.ziip.championshipscore.api.game.area.prepare.PrepareSessionManager editor) {
            ink.ziip.championshipscore.api.game.area.prepare.PrepareFixture.initialize(editor);
        }
        return fixture;
    }

    public static void gameMode(
            ink.ziip.championshipscore.api.game.instance.BaseGameInstance area,
            ink.ziip.championshipscore.api.game.model.GameRunMode mode)
            throws ReflectiveOperationException {
        set(
                field(area.getClass(), "run").get(area),
                "context",
                ink.ziip.championshipscore.api.game.start.GameExecutionContext.forRunMode(mode));
    }

    public static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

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
        field(target.getClass(), name).set(target, value);
    }

    public static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        T fixture = type.cast(unsafe.allocateInstance(type));
        if (fixture instanceof ink.ziip.championshipscore.api.game.instance.BaseGameInstance) {
            var constructor =
                    field(type, "run")
                            .getType()
                            .getDeclaredConstructor(
                                    ink.ziip.championshipscore.api.game.model.GameRunMode.class);
            constructor.setAccessible(true);
            set(
                    fixture,
                    "run",
                    constructor.newInstance(
                            ink.ziip.championshipscore.api.game.model.GameRunMode.GAME));
        }
        if (fixture instanceof ink.ziip.championshipscore.api.game.manager.GameManager games)
            set(
                    games,
                    "spectatorManager",
                    new ink.ziip.championshipscore.api.game.spectate.SpectatorManager(null, games));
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

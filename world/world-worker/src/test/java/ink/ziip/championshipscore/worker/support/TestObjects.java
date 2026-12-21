package ink.ziip.championshipscore.worker.support;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

/** Builds isolated Worker fixtures without starting a Bukkit plugin loader. */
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
        if (name.equals("manifest")
                && target
                        instanceof ink.ziip.championshipscore.worker.session.WorkerMatchSession host
                && host.runtime()
                        instanceof
                        ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime bingo)
            set(bingo, "manifest", value);
    }

    public static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        T obj = type.cast(unsafe.allocateInstance(type));
        if (obj instanceof ink.ziip.championshipscore.worker.session.WorkerMatchSession host) {
            var runtime =
                    allocate(
                            ink.ziip.championshipscore.worker.runtime.bingo.BingoWorkerRuntime
                                    .class);
            set(runtime, "host", host);
            set(host, "runtime", runtime);
            for (String key : java.util.List.of("audience", "seats", "round")) {
                var member = field(type, key);
                var constructor = member.getType().getDeclaredConstructor(type);
                constructor.setAccessible(true);
                member.set(obj, constructor.newInstance(host));
            }
        }
        return obj;
    }

    public static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

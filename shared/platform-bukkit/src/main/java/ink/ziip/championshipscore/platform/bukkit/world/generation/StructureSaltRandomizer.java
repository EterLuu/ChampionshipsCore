package ink.ziip.championshipscore.platform.bukkit.world.generation;

import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;
import java.util.logging.Level;

/** Applies a dimension's persisted placement salts during synchronous initialization. */
public final class StructureSaltRandomizer implements Listener {
    private final Plugin plugin;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Request> armed = new ConcurrentHashMap<>();

    private static final class Request {
        volatile boolean applied;
        volatile Throwable error;
    }

    public StructureSaltRandomizer(Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin);
    }

    public void arm(String name) {
        if (armed.putIfAbsent(name, new Request()) != null)
            throw new IllegalStateException("Already awaiting WorldInitEvent for " + name);
    }

    public void disarm(String name) {
        armed.remove(name);
    }

    public void verify(String name) {
        Request request = armed.get(name);
        if (request == null || !request.applied)
            throw new IllegalStateException(
                    "Structure protection unavailable for " + name,
                    request == null ? null : request.error);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWorldInit(WorldInitEvent event) {
        var world = event.getWorld();
        var request = armed.get(world.getName());
        if (request == null || request.applied || request.error != null) return;
        try {
            apply(world);
            request.applied = true;
        } catch (IOException
                | ReflectiveOperationException
                | RuntimeException
                | LinkageError failure) {
            request.error = failure;
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Cannot install structure salts in " + world.getName(),
                            failure);
        }
    }

    static Map<String, Integer> salts(
            Path directory, Map<String, Integer> defaults, IntSupplier random) throws IOException {
        Path path = directory.resolve(".cc-structure-salt");
        if (Files.isSymbolicLink(directory)) throw new IOException("Unexpected dimension link");
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(directory);
            var values = new Properties();
            defaults.forEach(
                    (key, original) -> {
                        int salt;
                        do {
                            salt = random.getAsInt() & Integer.MAX_VALUE;
                        } while (salt == original);
                        values.setProperty(key, Integer.toString(salt));
                    });
            var tmp = Files.createTempFile(directory, ".cc-structure-salt-", ".tmp");
            try {
                try (var out = Files.newOutputStream(tmp)) {
                    values.store(out, null);
                }
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid structure salt file");
        var values = new Properties();
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            values.load(in);
        }
        if (!values.stringPropertyNames().equals(defaults.keySet()))
            throw new IOException("Changed structure placement set");
        var result = new HashMap<String, Integer>();
        for (var key : defaults.keySet()) {
            int salt;
            try {
                salt = Integer.parseInt(values.getProperty(key));
            } catch (NumberFormatException malformed) {
                throw new IOException("Invalid structure salt", malformed);
            }
            if (salt < 0 || salt == defaults.get(key))
                throw new IOException("Invalid structure salt for " + key);
            result.put(key, salt);
        }
        return result;
    }

    private void apply(World world) throws ReflectiveOperationException, IOException {
        var loader = world.getClass().getClassLoader();
        Object level = call(world, "getHandle");
        Object source = call(level, "getChunkSource");
        Object state = call(source, "getGeneratorState");
        var spread =
                loader.loadClass(
                        "net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement");
        var keyed =
                loader.loadClass(
                        "net.minecraft.world.level.chunk.ChunkGeneratorStructureState$KeyedRandomSpreadStructurePlacement");
        var holder = loader.loadClass("net.minecraft.core.Holder");
        var value = holder.getMethod("value");
        var wrap = holder.getMethod("direct", Object.class);
        var structure =
                loader.loadClass("net.minecraft.world.level.levelgen.structure.StructureSet")
                        .getConstructor(
                                List.class,
                                loader.loadClass(
                                        "net.minecraft.world.level.levelgen.structure.placement.StructurePlacement"));
        var sets = new ArrayList<Object>((List<?>) call(state, "possibleStructureSets"));
        var defaults = new LinkedHashMap<String, Integer>();
        var names = new LinkedHashMap<Integer, String>();
        for (int index = 0; index < sets.size(); index++) {
            var placement = call(value.invoke(sets.get(index)), "placement");
            String name;
            if (placement.getClass() == keyed)
                name = keyed.getField("key").get(placement).toString();
            else if (placement.getClass() == spread) name = "unkeyed-" + index;
            else continue; // In particular, never change concentric stronghold rings.
            if (defaults.putIfAbsent(name, spread.getField("salt").getInt(placement)) != null)
                throw new IllegalStateException("Duplicate structure set " + name);
            names.put(index, name);
        }
        if (defaults.isEmpty())
            throw new IllegalStateException("No random-spread placements in " + world.getName());
        var salts = salts(world.getWorldFolder().toPath(), defaults, random::nextInt);
        var replacements = new IdentityHashMap<Object, Object>();
        for (var entry : names.entrySet()) {
            var original = value.invoke(sets.get(entry.getKey()));
            var placement = call(original, "placement");
            var copy =
                    replace(placement, placement.getClass() == keyed, salts.get(entry.getValue()));
            replacements.put(placement, copy);
            var updated = structure.newInstance(call(original, "structures"), copy);
            sets.set(entry.getKey(), wrap.invoke(null, updated));
        }
        var field = state.getClass().getDeclaredField("possibleStructureSets");
        field.setAccessible(true);
        field.set(state, List.copyOf(sets));
        // ChunkMap eagerly builds this index before WorldInitEvent. Keep locate and generation in
        // sync.
        var index = state.getClass().getDeclaredField("placementsForStructure");
        index.setAccessible(true);
        for (var row : ((Map<?, ?>) index.get(state)).values()) {
            @SuppressWarnings("unchecked")
            var placements = (List<Object>) row;
            placements.replaceAll(
                    valueToReplace -> replacements.getOrDefault(valueToReplace, valueToReplace));
        }
    }

    private static Object call(Object owner, String method) throws ReflectiveOperationException {
        return owner.getClass().getMethod(method).invoke(owner);
    }

    private static Object replace(Object original, boolean keyed, int salt)
            throws ReflectiveOperationException {
        Class<?> type = original.getClass();
        var args = new ArrayList<Object>();
        if (keyed) args.add(type.getField("key").get(original));
        args.add(type.getField("locateOffset").get(original));
        args.add(type.getField("frequencyReductionMethod").get(original));
        args.add(type.getField("frequency").get(original));
        args.add(salt);
        args.add(type.getField("exclusionZone").get(original));
        args.add(call(original, "spacing"));
        args.add(call(original, "separation"));
        args.add(call(original, "spreadType"));
        for (var ctor : type.getConstructors())
            if (ctor.getParameterCount() == args.size()) return ctor.newInstance(args.toArray());
        throw new NoSuchMethodException("Missing placement constructor for " + type);
    }
}

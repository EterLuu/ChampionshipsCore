package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import io.papermc.paper.math.Position;

import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Folia 26.3 only. Secondary dimensions must never run the primary-world bootstrap. */
public final class FoliaWorldLifecycleBridge implements WorldLifecycleBackend {
    private static final String REGION_SERVER = "io.papermc.paper.threadedregions.RegionizedServer";
    private final Plugin plugin;
    private final ClassLoader loader;

    public FoliaWorldLifecycleBridge(Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin);
        loader = plugin.getServer().getClass().getClassLoader();
    }

    /** Both getWorld(UUID) and getWorlds() iterate while other regions can be active. */
    static final class SnapshotMap<K, V> extends AbstractMap<K, V> {
        private volatile Map<K, V> snapshot;

        SnapshotMap(Map<K, V> original) {
            snapshot = Collections.unmodifiableMap(new LinkedHashMap<>(original));
        }

        @Override
        public V get(Object key) {
            return snapshot.get(key);
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return snapshot.entrySet();
        }

        @Override
        public Set<K> keySet() {
            return snapshot.keySet();
        }

        @Override
        public Collection<V> values() {
            return snapshot.values();
        }

        @Override
        public synchronized V put(K key, V value) {
            var copy = new LinkedHashMap<>(snapshot);
            V previous = copy.put(key, value);
            snapshot = Collections.unmodifiableMap(copy);
            return previous;
        }

        @Override
        public synchronized V remove(Object key) {
            var copy = new LinkedHashMap<>(snapshot);
            V previous = copy.remove(key);
            snapshot = Collections.unmodifiableMap(copy);
            return previous;
        }

        @Override
        public synchronized void clear() {
            snapshot = Map.of();
        }
    }

    private Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, true, loader);
    }

    private static Field field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object call(Object owner, String name) throws ReflectiveOperationException {
        return owner.getClass().getMethod(name).invoke(owner);
    }

    private void requireGlobal() throws ReflectiveOperationException {
        if (!Boolean.TRUE.equals(type(REGION_SERVER).getMethod("isGlobalTickThread").invoke(null)))
            throw new IllegalStateException("Expected Folia global scheduler");
    }

    @Override
    @SuppressWarnings("unchecked")
    public void installThreadSafeWorldMap() {
        try {
            requireGlobal();
            var craft = plugin.getServer();
            var field = field(craft, "worlds");
            var worlds = (Map<String, World>) field.get(craft);
            if (worlds instanceof SnapshotMap<?, ?>) return;
            var replacement = new SnapshotMap<>(worlds);
            field.set(craft, replacement);
            if (field.get(craft) != replacement)
                throw new IllegalStateException("World registry replacement failed");
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("Cannot install Folia world registry", e);
        }
    }

    @Override
    public World mount(String name, World.Environment environment, long seed) {
        try {
            requireGlobal();
            var creator = WorldLifecycleBackend.creator(name, environment, seed);
            // Vanilla spawn search synchronously reads chunks before Folia has any owning region.
            creator.forcedSpawnPosition(Position.block(0, 80, 0), 0, 0);
            var craft = plugin.getServer();
            if (!(field(craft, "worlds").get(craft) instanceof SnapshotMap<?, ?>))
                throw new IllegalStateException("Install world registry before mounting");
            if (craft.getWorld(name) != null || craft.getWorld(creator.key()) != null)
                throw new IllegalStateException("Dimension already loaded: " + name);
            return createSecondary(call(craft, "getServer"), creator);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("Cannot hot-mount Folia dimension " + name, e);
        }
    }

    private World createSecondary(Object server, WorldCreator creator)
            throws ReflectiveOperationException {
        var minecraft = type("net.minecraft.server.MinecraftServer");
        var registry = type("net.minecraft.core.registries.Registries");
        var holderProvider = type("net.minecraft.core.HolderLookup$Provider");
        var resourceKey = type("net.minecraft.resources.ResourceKey");
        var storageAccess =
                type("net.minecraft.world.level.storage.LevelStorageSource$LevelStorageAccess");
        var stem = type("net.minecraft.world.level.dimension.LevelStem");
        String stemName =
                switch (creator.environment()) {
                    case NORMAL -> "OVERWORLD";
                    case NETHER -> "NETHER";
                    case THE_END -> "END";
                    default -> throw new IllegalArgumentException("Unsupported dimension");
                };
        Object stemKey = stem.getField(stemName).get(null);
        Object dimension =
                type("org.bukkit.craftbukkit.util.CraftNamespacedKey")
                        .getMethod("toResourceKey", resourceKey, org.bukkit.NamespacedKey.class)
                        .invoke(null, registry.getField("DIMENSION").get(null), creator.key());
        var storage = minecraft.getField("storageSource").get(server);
        var access = call(server, "registryAccess");
        type("io.papermc.paper.world.migration.WorldFolderMigration")
                .getMethod(
                        "migrateApiWorld",
                        storageAccess,
                        holderProvider,
                        String.class,
                        resourceKey,
                        resourceKey)
                .invoke(null, storage, access, creator.name(), stemKey, dimension);
        var loaded =
                type("io.papermc.paper.world.PaperWorldLoader")
                        .getMethod("loadWorldData", minecraft, resourceKey, String.class)
                        .invoke(null, server, dimension, creator.name());

        // Always build fresh vanilla stems. A void holding-world generator must never leak here.
        var json = type("com.google.gson.JsonObject");
        var specification =
                type("net.minecraft.server.dedicated.DedicatedServerProperties$WorldDimensionData")
                        .getConstructor(json, String.class)
                        .newInstance(json.getConstructor().newInstance(), "normal");
        var dimensions =
                specification
                        .getClass()
                        .getMethod("create", holderProvider)
                        .invoke(specification, access);
        var options =
                type("net.minecraft.world.level.levelgen.WorldOptions")
                        .getConstructor(long.class, boolean.class, boolean.class)
                        .newInstance(creator.seed(), true, false);
        var settingsType = type("net.minecraft.world.level.levelgen.WorldGenSettings");
        var settings =
                settingsType
                        .getConstructor(options.getClass(), dimensions.getClass())
                        .newInstance(options, dimensions);
        var selected =
                ((Optional<?>)
                                dimensions
                                        .getClass()
                                        .getMethod("get", resourceKey)
                                        .invoke(dimensions, stemKey))
                        .orElseThrow();
        var dataRoot =
                (Path)
                        storageAccess
                                .getMethod("getDimensionPath", resourceKey)
                                .invoke(storage, dimension);
        var dataType = type("net.minecraft.world.level.storage.SavedDataStorage");
        var data =
                dataType.getConstructor(
                                Path.class, type("com.mojang.datafixers.DataFixer"), holderProvider)
                        .newInstance(
                                dataRoot.resolve("data"), call(server, "getFixerUpper"), access);
        // Do not overwrite a persisted world with a different receipt seed.
        if (java.nio.file.Files.exists(dataRoot.resolve("data/minecraft/world_gen_settings.dat"))) {
            var stored =
                    dataType.getMethod(
                                    "get",
                                    type("net.minecraft.world.level.saveddata.SavedDataType"))
                            .invoke(data, settingsType.getField("TYPE").get(null));
            if (stored == null || (long) call(call(stored, "options"), "seed") != creator.seed())
                throw new IllegalStateException(
                        "Missing or mismatched saved generation settings for " + creator.name());
        }
        dataType.getMethod(
                        "set",
                        type("net.minecraft.world.level.saveddata.SavedDataType"),
                        type("net.minecraft.world.level.saveddata.SavedData"))
                .invoke(data, settingsType.getField("TYPE").get(null), settings);
        var spawners =
                creator.environment() == World.Environment.NORMAL
                        ? List.of(
                                type("net.minecraft.world.level.levelgen.PhantomSpawner")
                                        .getConstructor()
                                        .newInstance(),
                                type("net.minecraft.world.level.levelgen.PatrolSpawner")
                                        .getConstructor()
                                        .newInstance(),
                                type("net.minecraft.world.entity.npc.CatSpawner")
                                        .getConstructor()
                                        .newInstance(),
                                type("net.minecraft.world.entity.ai.village.VillageSiege")
                                        .getConstructor()
                                        .newInstance(),
                                type("net.minecraft.world.entity.npc.wanderingtrader.WanderingTraderSpawner")
                                        .getConstructor(dataType)
                                        .newInstance(data))
                        : List.of();
        var executor = type("net.minecraft.util.Util").getMethod("backgroundExecutor").invoke(null);
        var biomeSeed =
                type("net.minecraft.world.level.biome.BiomeManager")
                        .getMethod("obfuscateSeed", long.class)
                        .invoke(null, creator.seed());
        var levelType = type("net.minecraft.server.level.ServerLevel");
        var constructor =
                levelType.getConstructor(
                        minecraft,
                        java.util.concurrent.Executor.class,
                        storageAccess,
                        settingsType,
                        resourceKey,
                        stem,
                        boolean.class,
                        long.class,
                        List.class,
                        boolean.class,
                        resourceKey,
                        World.Environment.class,
                        org.bukkit.generator.ChunkGenerator.class,
                        org.bukkit.generator.BiomeProvider.class,
                        dataType,
                        loaded.getClass());
        var level =
                constructor.newInstance(
                        server,
                        executor,
                        storage,
                        settings,
                        dimension,
                        selected,
                        false,
                        biomeSeed,
                        spawners,
                        true,
                        stemKey,
                        creator.environment(),
                        null,
                        null,
                        data,
                        loaded);
        var world = (World) call(level, "getWorld");
        if (plugin.getServer().getWorld(creator.name()) != world
                || world.getSeed() != creator.seed()
                || world.getEnvironment() != creator.environment())
            throw new IllegalStateException("Unexpected world registration for " + creator.name());
        minecraft.getMethod("addLevel", levelType).invoke(server, level);
        minecraft
                .getMethod("initWorld", levelType, WorldCreator.class)
                .invoke(server, level, creator);
        levelType.getMethod("setSpawnSettings", boolean.class).invoke(level, true);
        minecraft.getMethod("prepareLevel", levelType).invoke(server, level);
        return world;
    }

    @Override
    public boolean drained(World world) {
        try {
            requireGlobal();
            var level = call(world, "getHandle");
            if (!((List<?>) call(level, "players")).isEmpty()) return false;
            var pending = (Set<?>) field(level, "pendingTeleports").get(level);
            synchronized (pending) {
                if (!pending.isEmpty()) return false;
            }
            var scheduler = call(level, "moonrise$getChunkTaskScheduler");
            var holders = scheduler.getClass().getField("chunkHolderManager").get(scheduler);
            if ((int) call(holders, "size") != 0) return false;
            var regioniser = level.getClass().getField("regioniser").get(level);
            boolean[] any = {false};
            regioniser
                    .getClass()
                    .getMethod("computeForAllRegionsUnsynchronised", Consumer.class)
                    .invoke(regioniser, (Consumer<Object>) ignored -> any[0] = true);
            return !any[0];
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException(
                    "Unable to establish drain state of " + world.getName(), e);
        }
    }

    @Override
    public boolean close(List<World> worlds) {
        WorldLifecycleBackend.requireTriad(worlds);
        return closeFailedMount(worlds);
    }

    @Override
    public boolean closeFailedMount(List<World> worlds) {
        if (!WorldLifecycleBackend.sameGeneration(worlds)) return false;
        try {
            requireGlobal();
            var craft = plugin.getServer();
            var server = call(craft, "getServer");
            var global = type(REGION_SERVER).getMethod("getInstance").invoke(null);
            var active = (CopyOnWriteArrayList<?>) field(global, "worlds").get(global);
            var bukkit = (Map<?, ?>) field(craft, "worlds").get(craft);
            var remove =
                    server.getClass()
                            .getMethod(
                                    "removeLevel", type("net.minecraft.server.level.ServerLevel"));
            var cacheClose =
                    type("net.minecraft.server.level.ServerChunkCache")
                            .getMethod("close", boolean.class);
            List<Object> levels = new ArrayList<>();
            for (var world : worlds) {
                if (craft.getWorlds().getFirst() == world
                        || bukkit.get(world.getName()) != world
                        || !drained(world)) return false;
                var level = call(world, "getHandle");
                if (!active.contains(level)) return false;
                levels.add(level);
            }
            for (var world : worlds) if (!new WorldUnloadEvent(world).callEvent()) return false;
            // Unload handlers may have acquired new tickets or scheduled a teleport.
            for (var world : worlds)
                if (!drained(world) || bukkit.get(world.getName()) != world) return false;
            for (int i = 0; i < levels.size(); i++) {
                var level = levels.get(i);
                if (!active.remove(level)) throw new IllegalStateException("Missing Folia world");
                remove.invoke(server, level);
                if (!bukkit.remove(worlds.get(i).getName(), worlds.get(i)))
                    throw new IllegalStateException("Missing Bukkit world");
            }
            for (var level : levels) cacheClose.invoke(call(level, "getChunkSource"), false);
            plugin.getLogger()
                    .info(
                            "Closed drained Folia worlds (0 regions, 0 holders): "
                                    + worlds.stream().map(World::getName).toList());
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            plugin.getLogger()
                    .log(Level.WARNING, "Folia retirement deferred to idle supervisor", e);
            return false;
        }
    }
}

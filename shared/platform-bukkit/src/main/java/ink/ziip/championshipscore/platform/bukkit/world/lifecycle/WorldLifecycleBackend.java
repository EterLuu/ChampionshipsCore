package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.util.List;

/** Global-thread physical dimension operations. The owner holds the generation lease throughout. */
public interface WorldLifecycleBackend {
    default void installThreadSafeWorldMap() {}

    World mount(String name, World.Environment environment, long seed);

    boolean drained(World world);

    /** True only when every original dimension has closed. False forbids directory deletion. */
    boolean close(List<World> worlds);

    /** A failed remount may have registered only a prefix of the requested dimensions. */
    default boolean closeFailedMount(List<World> worlds) {
        return worlds.size() == 3 && close(worlds);
    }

    static boolean sameGeneration(List<World> worlds) {
        if (worlds.isEmpty() || worlds.size() > 3) return false;
        String base = worlds.getFirst().getName().replaceFirst("_(nether|the_end)$", "");
        if (!base.matches("[a-z][a-z0-9_]{0,39}_g[1-9][0-9]{0,17}")) return false;
        var names = new java.util.HashSet<>(List.of(base, base + "_nether", base + "_the_end"));
        return worlds.stream().allMatch(w -> names.remove(w.getName()));
    }

    static WorldCreator creator(String name, World.Environment environment, long seed) {
        if (!name.matches("[a-z][a-z0-9_]{0,39}_g[1-9][0-9]*(?:_nether|_the_end)?")
                || environment == World.Environment.CUSTOM) {
            throw new IllegalArgumentException("Invalid secondary dimension: " + name);
        }
        // In 26.3 keepSpawnLoaded is always false. Do not acquire a permanent spawn ticket.
        return new WorldCreator(name).environment(environment).seed(seed).generateStructures(true);
    }

    static void requireTriad(List<World> worlds) {
        if (worlds.size() != 3
                || worlds.stream().map(World::getUID).distinct().count() != 3
                || worlds.stream().mapToLong(World::getSeed).distinct().count() != 1
                || !worlds.stream()
                        .map(World::getEnvironment)
                        .toList()
                        .equals(
                                List.of(
                                        World.Environment.NORMAL,
                                        World.Environment.NETHER,
                                        World.Environment.THE_END))) {
            throw new IllegalArgumentException("Expected a complete world triad");
        }
        String base = worlds.getFirst().getName();
        if (!base.matches("[a-z][a-z0-9_]{0,39}_g[1-9][0-9]*")
                || !(base + "_nether").equals(worlds.get(1).getName())
                || !(base + "_the_end").equals(worlds.get(2).getName())) {
            throw new IllegalArgumentException("Refusing to retire unrelated dimensions");
        }
    }
}

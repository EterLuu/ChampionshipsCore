package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules.Phase;
import ink.ziip.championshipscore.protocol.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.MatchManifest;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * Owns the environmental lifecycle of the dedicated Bingo worlds.
 *
 * <p>The worlds are generated before a match is committed and players may spend the introduction
 * and scatter countdown inside loaded chunks. Keeping normal world simulation enabled during that
 * window makes the effective starting state depend on how long the worker has been online. The
 * waiting phase therefore freezes environmental progression without removing chunk-generation
 * entities such as villagers. Normal survival rules are restored atomically on the global region
 * thread when the match begins.
 */
final class WorkerWorldController {
    private final Plugin plugin;
    private final WorkerConfig config;

    WorkerWorldController(Plugin plugin, WorkerConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    void configureAndFreeze(World world) {
        BingoWorldRules.configure(world);
        world.getWorldBorder().setCenter(0, 0);
        world.getWorldBorder().setSize(WorkerScatterPlan.WORLD_SIZE);
        apply(world, Phase.WAITING);
    }

    void endMatch() {
        var worlds = configuredWorlds();
        for (World world : worlds) apply(world, Phase.WAITING);
        BingoWorldRules.setPvp(worlds, true);
    }

    /**
     * Enables normal survival simulation immediately before the authoritative RUNNING transition.
     */
    boolean startMatch(MatchManifest manifest) {
        List<World> worlds = configuredWorlds();
        if (worlds.size() != 3) return false;
        for (World world : worlds) {
            apply(world, Phase.RUNNING);
            BingoWorldRules.applyVariant(world, manifest.scoring().variant());
        }
        return true;
    }

    private List<World> configuredWorlds() {
        World overworld = plugin.getServer().getWorld(config.overworld());
        World nether = plugin.getServer().getWorld(config.nether());
        World end = plugin.getServer().getWorld(config.end());
        if (overworld == null || nether == null || end == null) {
            plugin.getLogger()
                    .severe(
                            "Unable to change Bingo world phase: one or more dimensions are"
                                    + " unavailable");
            return List.of();
        }
        return List.of(overworld, nether, end);
    }

    private void apply(World world, Phase phase) {
        BingoWorldRules.applyPhase(world, phase, world.getName().equals(config.overworld()));
    }

    void setPvp(boolean enabled) {
        BingoWorldRules.setPvp(
                java.util.Arrays.asList(
                        plugin.getServer().getWorld(config.overworld()),
                        plugin.getServer().getWorld(config.nether()),
                        plugin.getServer().getWorld(config.end())),
                enabled);
    }

    Location introductionLocation(MatchManifest manifest) {
        BingoLocationSnapshot configured = manifest.runtimeRules().introductionSpawn();
        return configured == null ? spectatorLocation(manifest) : location(configured);
    }

    Location spectatorLocation(MatchManifest manifest) {
        BingoLocationSnapshot configured = manifest.runtimeRules().spectatorSpawn();
        if (configured != null) return location(configured);
        World world = plugin.getServer().getWorld(config.overworld());
        return world == null ? null : world.getSpawnLocation();
    }

    private Location location(BingoLocationSnapshot snapshot) {
        String worldName =
                switch (snapshot.dimension()) {
                    case OVERWORLD -> config.overworld();
                    case NETHER -> config.nether();
                    case THE_END -> config.end();
                };
        World world = plugin.getServer().getWorld(worldName);
        return world == null
                ? null
                : new Location(
                        world,
                        snapshot.x(),
                        snapshot.y(),
                        snapshot.z(),
                        snapshot.yaw(),
                        snapshot.pitch());
    }

    boolean isBingoWorldName(String name) {
        if (name == null) return false;
        return name.equals(config.overworld())
                || name.equals(config.nether())
                || name.equals(config.end());
    }

    World prepare(MatchManifest manifest) {
        var worlds = configuredWorlds();
        if (worlds.isEmpty()) return null;
        for (World world : worlds) apply(world, Phase.WAITING);
        BingoWorldRules.setPvp(worlds, false);
        return manifest.scoring().variant().remix() == BingoRemix.NETHER
                ? worlds.get(1)
                : worlds.get(0);
    }
}

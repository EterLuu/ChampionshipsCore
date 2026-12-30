package ink.ziip.championshipscore.worker.world;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoWorldRules.Phase;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldService;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.platform.bukkit.world.portal.PortalDepartureListener;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.bingo.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.seed.WorkerSeedFilter;

import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/** A slot owns its three worlds independently of the other game. */
public final class WorkerWorldController {
    private final Plugin plugin;
    private final WorkerConfig config;

    public WorkerWorldController(Plugin plugin, WorkerConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    private ManagedWorldSlot slot;

    public void configure(WorldBorderSpec spec) {
        slot.configure(spec);
    }

    private Runnable closePortals = () -> {};
    private volatile boolean resetting;
    private volatile boolean promotionFailed;

    public CompletionStage<Void> initialize(ManagedWorldService service, WorldBorderSpec spec) {
        var game = GameType.fromSlot(config.slotId());
        var filter = new WorkerSeedFilter(plugin, config.seedFilter());
        slot =
                service.register(
                        game,
                        spec,
                        () ->
                                game == GameType.BINGO && config.seedFilter().enabled()
                                        ? filter.selectSeed(true).orElseThrow()
                                        : ThreadLocalRandom.current().nextLong(),
                        this::configureAndFreeze);
        return promote();
    }

    public boolean available() {
        return slot != null && slot.active() != null && !resetting && !promotionFailed;
    }

    public CompletionStage<Void> promote() {
        resetting = true;
        promotionFailed = false;
        closePortals();
        CompletionStage<Void> promotion;
        try {
            promotion = slot.promote();
        } catch (RuntimeException failure) {
            promotion = CompletableFuture.failedFuture(failure);
        }
        return promotion.whenComplete(
                (ignored, error) -> {
                    promotionFailed = error != null;
                    resetting = false;
                    if (error != null)
                        plugin.getLogger()
                                .log(
                                        Level.SEVERE,
                                        "World promotion failed for " + config.slotId(),
                                        error);
                });
    }

    private void closePortals() {
        Runnable closer = closePortals;
        closePortals = () -> {};
        try {
            closer.run();
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "Portal cleanup failed for " + config.slotId(), failure);
        }
    }

    public WorldTriad triad() {
        return slot.active();
    }

    public Map<String, UUID> worldIds() {
        return slot.active().ids();
    }

    public String overworld() {
        return slot == null ? config.slotId() : slot.active().overworld().getName();
    }

    public String nether() {
        return slot == null ? config.slotId() + "_nether" : slot.active().nether().getName();
    }

    String end() {
        return slot == null ? config.slotId() + "_the_end" : slot.active().end().getName();
    }

    void configureAndFreeze(World world) {
        if (config.slotId().equals("bingo")) BingoWorldRules.configure(world);
        else {
            world.setGameRule(GameRules.KEEP_INVENTORY, false);
            world.setGameRule(GameRules.LOCATOR_BAR, false);
            world.setGameRule(GameRules.SPECTATORS_GENERATE_CHUNKS, false);
            world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
            world.setGameRule(GameRules.SHOW_DEATH_MESSAGES, false);
            world.setDifficulty(org.bukkit.Difficulty.NORMAL);
        }

        apply(world, Phase.WAITING);
    }

    public void endMatch() {
        closePortals();
        var worlds = loadedWorlds();
        if (worlds.size() < 3)
            plugin.getLogger()
                    .warning("Only " + worlds.size() + " dimensions loaded for " + config.slotId());
        for (World world : worlds) apply(world, Phase.WAITING);
        BingoWorldRules.setPvp(worlds, true);
    }

    /**
     * Enables normal survival simulation immediately before the authoritative RUNNING transition.
     */
    public boolean startMatch(MatchManifest manifest, PortalDepartureListener listener) {
        List<World> worlds = configuredWorlds();
        if (worlds.size() != 3) return false;
        for (World world : worlds) {
            apply(world, Phase.RUNNING);
            if (manifest.gameType() == GameType.BINGO)
                BingoWorldRules.applyVariant(world, manifest.scoring().variant());
        }
        if (manifest.gameType() == GameType.MINEHUNT) setPvp(true);
        closePortals = slot.openPortals(slot.active(), listener);
        return true;
    }

    private List<World> loadedWorlds() {
        var worlds = new ArrayList<World>(3);
        for (String name : List.of(overworld(), nether(), end())) {
            World world = plugin.getServer().getWorld(name);
            if (world != null) worlds.add(world);
        }
        return worlds;
    }

    private List<World> configuredWorlds() {
        var worlds = loadedWorlds();
        if (worlds.size() < 3) {
            plugin.getLogger()
                    .severe(
                            "Unable to change world phase: one or more dimensions are"
                                    + " unavailable");
            return List.of();
        }
        return worlds;
    }

    private void apply(World world, Phase phase) {
        if (config.slotId().equals("minehunt")) {
            boolean live = phase == Phase.RUNNING;
            world.setGameRule(GameRules.ADVANCE_TIME, live);
            world.setGameRule(GameRules.ADVANCE_WEATHER, live);
            world.setGameRule(GameRules.SPAWN_MOBS, live);
            world.setGameRule(GameRules.SPAWN_MONSTERS, live);
            world.setGameRule(GameRules.SPAWNER_BLOCKS_WORK, live);
            world.setGameRule(GameRules.RANDOM_TICK_SPEED, live ? 3 : 0);
            if (live && world.getEnvironment() == World.Environment.NORMAL) {
                world.setTime(0);
                world.setStorm(false);
                world.setThundering(false);
            }
            return;
        }
        BingoWorldRules.applyPhase(
                world, phase, world.getEnvironment() == World.Environment.NORMAL);
    }

    public void setPvp(boolean enabled) {
        BingoWorldRules.setPvp(loadedWorlds(), enabled);
    }

    public Location introductionLocation(MatchManifest manifest) {
        BingoLocationSnapshot configured =
                manifest.gameType() == GameType.MINEHUNT
                        ? null
                        : manifest.runtimeRules().introductionSpawn();
        return configured == null ? spectatorLocation(manifest) : location(configured);
    }

    public Location spectatorLocation(MatchManifest manifest) {
        BingoLocationSnapshot configured =
                manifest.gameType() == GameType.MINEHUNT
                        ? null
                        : manifest.runtimeRules().spectatorSpawn();
        if (configured != null) return location(configured);
        World world = plugin.getServer().getWorld(overworld());
        return world == null ? null : world.getSpawnLocation();
    }

    private Location location(BingoLocationSnapshot snapshot) {
        String worldName =
                switch (snapshot.dimension()) {
                    case OVERWORLD -> overworld();
                    case NETHER -> nether();
                    case THE_END -> end();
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

    public boolean ownsWorldName(String name) {
        if (name == null) return false;
        return name.equals(overworld()) || name.equals(nether()) || name.equals(end());
    }

    public World prepare(MatchManifest manifest) {
        if (!available() || !config.slotId().equals(manifest.slotId())) return null;
        slot.markUsed(slot.active());
        var spec = manifest.worldBorder();
        slot.configure(spec);
        slot.active().borders(spec);
        var worlds = configuredWorlds();
        if (worlds.isEmpty()) return null;
        for (World world : worlds) apply(world, Phase.WAITING);
        BingoWorldRules.setPvp(worlds, false);
        return manifest.gameType() == GameType.BINGO
                        && manifest.scoring().variant().remix() == BingoRemix.NETHER
                ? worlds.get(1)
                : worlds.get(0);
    }
}

package ink.ziip.championshipscore.platform.bukkit.world;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Finds safe scatter locations without synchronously loading chunks. Block inspection is executed
 * by the owning region and player mutations by each player's entity scheduler, on both Paper and
 * Folia.
 */
public final class SafeScatterService {
    private static final int MAX_CONCURRENT_SEARCHES = 4;
    private static final int MIN_RING_RADIUS = 8;
    private static final double MIN_PLAYER_DISTANCE_SQ = 24 * 24;

    private static final class WaterBiomes {
        private static final Set<Biome> VALUES =
                Set.of(
                        Biome.OCEAN,
                        Biome.DEEP_OCEAN,
                        Biome.WARM_OCEAN,
                        Biome.LUKEWARM_OCEAN,
                        Biome.DEEP_LUKEWARM_OCEAN,
                        Biome.COLD_OCEAN,
                        Biome.DEEP_COLD_OCEAN,
                        Biome.FROZEN_OCEAN,
                        Biome.DEEP_FROZEN_OCEAN,
                        Biome.RIVER,
                        Biome.FROZEN_RIVER);
    }

    private final PlatformScheduler scheduler;
    private final java.util.logging.Logger logger;
    private volatile boolean cancelled;
    private final Plugin plugin;
    private final Predicate<Player> eligible;

    public SafeScatterService(Plugin plugin) {
        this(plugin, player -> true);
    }

    /** The admission predicate runs on the player's entity thread immediately before teleport. */
    public SafeScatterService(Plugin plugin, Predicate<Player> eligible) {
        this.plugin = plugin;
        this.eligible = java.util.Objects.requireNonNull(eligible);
        this.scheduler = new PlatformScheduler(plugin);
        this.logger = plugin.getLogger();
    }

    /** Permanently cancels this match-owned scatter service after settlement or abort. */
    public void cancelPending() {
        cancelled = true;
    }

    /**
     * Finds a safe column within inclusive bounds, without falling back to the shared world spawn.
     */
    public CompletableFuture<Location> findSafeLocationAsync(
            World world, int minX, int maxX, int minZ, int maxZ, int maxTries) {
        if (world == null || minX > maxX || minZ > maxZ) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Invalid scatter search bounds"));
        }
        return findBoundedSpotAsync(world, minX, maxX, minZ, maxZ, Math.max(8, maxTries));
    }

    private CompletableFuture<Location> findBoundedSpotAsync(
            World world, int minX, int maxX, int minZ, int maxZ, int triesLeft) {
        if (cancelled)
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException());
        if (triesLeft <= 0)
            return CompletableFuture.failedFuture(
                    new IllegalStateException(
                            "No safe Bingo location within ["
                                    + minX
                                    + ","
                                    + maxX
                                    + "] x ["
                                    + minZ
                                    + ","
                                    + maxZ
                                    + "] in "
                                    + world.getName()));
        Random random = ThreadLocalRandom.current();
        int x = random.nextInt(minX, maxX + 1);
        int z = random.nextInt(minZ, maxZ + 1);
        Location region = new Location(world, x, 0, z);
        return world.getChunkAtAsync(region)
                .thenCompose(
                        chunk ->
                                scheduler.supplyAt(
                                        region, () -> cancelled ? null : toTopSafe(world, x, z)))
                .thenCompose(
                        location ->
                                location != null
                                        ? CompletableFuture.completedFuture(location)
                                        : findBoundedSpotAsync(
                                                world, minX, maxX, minZ, maxZ, triesLeft - 1));
    }

    public void performScatterAsync(
            World world, List<Player> players, int radius, int maxTries, Runnable onComplete) {
        performScatterAsync(world, players, radius, 0, maxTries, onComplete);
    }

    public void performScatterAsync(
            World world,
            List<Player> players,
            int radius,
            int jitter,
            int maxTries,
            Runnable onComplete) {
        scatterWithResult(
                world,
                players,
                radius,
                jitter,
                maxTries,
                ignored -> {
                    if (onComplete != null) onComplete.run();
                });
    }

    /**
     * Reports connections that were not placed, including retired entities and rejected teleports.
     */
    public void scatterWithResult(
            World world,
            List<Player> players,
            int radius,
            int jitter,
            int maxTries,
            Consumer<List<Player>> onComplete) {
        if (cancelled) return;
        var snapshot = List.copyOf(players);
        if (world == null || snapshot.isEmpty()) {
            onComplete.accept(snapshot);
            return;
        }
        int discRadius = Math.max(1, radius);
        int radialJitter = Math.max(0, jitter);
        int tries = Math.max(8, maxTries);
        scheduler
                .supplyGlobal(() -> world.getSpawnLocation().clone())
                .whenComplete(
                        (spawn, failure) -> {
                            if (cancelled) return;
                            if (failure != null) {
                                logger.log(
                                        java.util.logging.Level.WARNING,
                                        "Bingo scatter spawn lookup failed",
                                        failure);
                                onComplete.accept(snapshot);
                                return;
                            }
                            processPlayersAsync(
                                    world,
                                    spawn,
                                    snapshot.size(),
                                    discRadius,
                                    radialJitter,
                                    tries,
                                    locations ->
                                            placePlayers(snapshot, locations, spawn, onComplete));
                        });
    }

    private void placePlayers(
            List<Player> players,
            List<Location> locations,
            Location spawn,
            Consumer<List<Player>> onComplete) {
        if (cancelled) return;
        var teleports = new ArrayList<CompletableFuture<Boolean>>();
        for (int i = 0; i < players.size(); i++) {
            teleports.add(teleportReset(players.get(i), locations.get(i)));
        }
        CompletableFuture.allOf(teleports.toArray(CompletableFuture[]::new))
                .thenRun(
                        () -> {
                            if (cancelled) return;
                            List<Player> rejected = new ArrayList<>();
                            for (int i = 0; i < players.size(); i++) {
                                if (!Boolean.TRUE.equals(teleports.get(i).getNow(false)))
                                    rejected.add(players.get(i));
                            }
                            scheduler.runAt(
                                    spawn,
                                    () -> {
                                        if (!cancelled) onComplete.accept(List.copyOf(rejected));
                                    });
                        });
    }

    private void processPlayersAsync(
            World world,
            Location spawn,
            int playerCount,
            int radius,
            int jitter,
            int tries,
            Consumer<List<Location>> onAllDone) {
        if (playerCount == 0) {
            onAllDone.accept(List.of());
            return;
        }
        Location[] locations = new Location[playerCount];
        AtomicInteger nextIndex = new AtomicInteger();
        AtomicInteger remaining = new AtomicInteger(playerCount);
        List<Location> taken = Collections.synchronizedList(new ArrayList<>());
        int workers = Math.min(MAX_CONCURRENT_SEARCHES, playerCount);
        for (int worker = 0; worker < workers; worker++) {
            findNextSpotAsync(
                    world, spawn, locations, taken, nextIndex, remaining, radius, jitter, tries,
                    onAllDone);
        }
    }

    private void findNextSpotAsync(
            World world,
            Location spawn,
            Location[] locations,
            List<Location> taken,
            AtomicInteger nextIndex,
            AtomicInteger remaining,
            int radius,
            int jitter,
            int tries,
            Consumer<List<Location>> onAllDone) {
        int index = nextIndex.getAndIncrement();
        if (index >= locations.length) return;
        Consumer<Location> onLocation =
                location -> {
                    locations[index] = location;
                    if (remaining.decrementAndGet() == 0) {
                        onAllDone.accept(List.of(locations));
                        return;
                    }
                    findNextSpotAsync(
                            world, spawn, locations, taken, nextIndex, remaining, radius, jitter,
                            tries, onAllDone);
                };
        if (jitter > 0)
            findReservedSpotAsync(world, spawn, taken, radius, jitter, tries, onLocation);
        else findSingleSpotAsync(world, spawn, taken, radius, jitter, tries, onLocation);
    }

    /** A synchronous chunk request rejection must settle its slot in the scatter batch too. */
    private static CompletableFuture<Chunk> loadChunk(Location location) {
        try {
            return location.getWorld().getChunkAtAsync(location);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private void findSingleSpotAsync(
            World world,
            Location spawn,
            List<Location> taken,
            int radius,
            int jitter,
            int triesLeft,
            Consumer<Location> callback) {
        if (cancelled) return;
        if (triesLeft <= 0) {
            logger.warning(
                    "Bingo scatter exhausted safe-location attempts; using spawn fallback in "
                            + world.getName());
            loadChunk(spawn)
                    .thenCompose(
                            chunk ->
                                    scheduler.supplyAt(
                                            spawn, () -> fallbackWorldSpawn(world, spawn)))
                    .whenComplete(
                            (location, error) -> {
                                if (error == null) callback.accept(location);
                                else callback.accept(spawn.clone().add(0.5, 1.0, 0.5));
                            });
            return;
        }

        Random random = ThreadLocalRandom.current();
        double angle = random.nextDouble() * Math.PI * 2.0;
        double distance =
                jitter == 0
                        ? radius * Math.sqrt(random.nextDouble())
                        : Math.max(MIN_RING_RADIUS, radius + random.nextInt(-jitter, jitter + 1));
        int x = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * distance);
        int z = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * distance);
        Location candidateRegion = new Location(world, x, 0, z);

        loadChunk(candidateRegion)
                .thenCompose(
                        chunk -> scheduler.supplyAt(candidateRegion, () -> toTopSafe(world, x, z)))
                .whenComplete(
                        (candidate, error) -> {
                            if (error != null) {
                                callback.accept(spawn.clone().add(0.5, 1.0, 0.5));
                            } else if (candidate != null) callback.accept(candidate);
                            else
                                findSingleSpotAsync(
                                        world,
                                        spawn,
                                        taken,
                                        radius,
                                        jitter,
                                        triesLeft - 1,
                                        callback);
                        });
    }

    private void findReservedSpotAsync(
            World world,
            Location spawn,
            List<Location> taken,
            int radius,
            int jitter,
            int tries,
            Consumer<Location> callback) {
        if (tries <= 0) {
            findSingleSpotAsync(
                    world,
                    spawn,
                    taken,
                    radius,
                    jitter,
                    0,
                    candidate -> {
                        taken.add(candidate);
                        callback.accept(candidate);
                    });
            return;
        }
        findSingleSpotAsync(
                world,
                spawn,
                taken,
                radius,
                jitter,
                tries,
                candidate -> {
                    if (reserveLocation(candidate, taken)) callback.accept(candidate);
                    else
                        findReservedSpotAsync(
                                world, spawn, taken, radius, jitter, tries - 1, callback);
                });
    }

    private boolean sufficientlySeparated(Location candidate, List<Location> taken) {
        synchronized (taken) {
            for (Location used : taken) {
                if (used != null
                        && used.getWorld() == candidate.getWorld()
                        && used.distanceSquared(candidate) < MIN_PLAYER_DISTANCE_SQ) return false;
            }
            return true;
        }
    }

    private boolean reserveLocation(Location candidate, List<Location> taken) {
        synchronized (taken) {
            if (!sufficientlySeparated(candidate, taken)) return false;
            taken.add(candidate);
            return true;
        }
    }

    private Location toTopSafe(World world, int x, int z) {
        if (world.getEnvironment() == World.Environment.NETHER) return toNetherSafe(world, x, z);
        int surfaceY = world.getHighestBlockYAt(x, z);
        Biome biome = world.getBiome(x, surfaceY, z);
        if (biome != null && WaterBiomes.VALUES.contains(biome)) return null;
        Block top = world.getBlockAt(x, surfaceY, z);
        if (top.getType().isAir()) top = world.getBlockAt(x, surfaceY - 1, z);
        int y = top.getY();
        if (!withinSafeY(world, y)) return null;
        if (!isSolidGround(top.getType()) || isHazardGround(top.getType())) return null;
        if (!isClearSpace(world.getBlockAt(x, y + 1, z).getType())) return null;
        if (!isClearSpace(world.getBlockAt(x, y + 2, z).getType())) return null;
        return new Location(world, x + 0.5, y + 1.01, z + 0.5);
    }

    private Location toNetherSafe(World world, int x, int z) {
        int top = Math.min(world.getMaxHeight() - 10, 100);
        int bottom = world.getMinHeight() + 4;
        for (int y = top; y >= bottom; y--) {
            Block ground = world.getBlockAt(x, y, z);
            if (!isSolidGround(ground.getType()) || isHazardGround(ground.getType())) continue;
            if (!isClearSpace(world.getBlockAt(x, y + 1, z).getType())) continue;
            if (!isClearSpace(world.getBlockAt(x, y + 2, z).getType())) continue;
            return new Location(world, x + 0.5, y + 1.01, z + 0.5);
        }
        return null;
    }

    private boolean withinSafeY(World world, int y) {
        return switch (world.getEnvironment()) {
            case NORMAL -> y >= 54 && y <= 300;
            case NETHER -> y >= world.getMinHeight() + 6 && y <= world.getMaxHeight() - 6;
            case THE_END -> y >= 40 && y <= 300;
            default -> true;
        };
    }

    private Location fallbackWorldSpawn(World world, Location spawn) {
        Location safe = toTopSafe(world, spawn.getBlockX(), spawn.getBlockZ());
        return safe != null ? safe : spawn.clone().add(0.5, 1.0, 0.5);
    }

    private CompletableFuture<Boolean> teleportReset(Player player, Location location) {
        if (cancelled) return CompletableFuture.completedFuture(false);
        return loadChunk(location)
                .thenCompose(
                        chunk ->
                                scheduler.supplyEntity(
                                        player,
                                        () ->
                                                admitted(player)
                                                        ? player.teleportAsync(location)
                                                        : CompletableFuture.completedFuture(false)))
                .thenCompose(
                        teleport ->
                                teleport == null
                                        ? CompletableFuture.completedFuture(false)
                                        : teleport)
                .thenCompose(
                        success ->
                                scheduler.supplyEntity(
                                        player,
                                        () -> {
                                            if (!admitted(player)) return false;
                                            if (!Boolean.TRUE.equals(success)) {
                                                logger.warning(
                                                        "Bingo scatter teleport rejected: player="
                                                                + player.getName());
                                                return false;
                                            }
                                            player.setFallDistance(0f);
                                            player.setFireTicks(0);
                                            logger.info(
                                                    "Bingo scatter placed: player="
                                                            + player.getName()
                                                            + ", world="
                                                            + location.getWorld().getName()
                                                            + ", x="
                                                            + location.getX()
                                                            + ", y="
                                                            + location.getY()
                                                            + ", z="
                                                            + location.getZ());
                                            return true;
                                        }))
                .exceptionally(
                        error -> {
                            logger.log(
                                    java.util.logging.Level.WARNING,
                                    "Bingo scatter teleport failed: player=" + player.getUniqueId(),
                                    error);
                            return false;
                        });
    }

    private boolean admitted(Player player) {
        return !cancelled
                && plugin.isEnabled()
                && player.isOnline()
                && plugin.getServer().getPlayer(player.getUniqueId()) == player
                && eligible.test(player);
    }

    private boolean isClearSpace(Material material) {
        if (material.isAir()) return true;
        if (isLiquid(material)) return false;
        return !material.isOccluding();
    }

    private boolean isSolidGround(Material material) {
        return material != null && !material.isAir() && material.isSolid() && !isLiquid(material);
    }

    private boolean isLiquid(Material material) {
        return material == Material.WATER || material == Material.LAVA;
    }

    private boolean isHazardGround(Material material) {
        return switch (material) {
            case SAND,
                    RED_SAND,
                    GRAVEL,
                    CACTUS,
                    CAMPFIRE,
                    SOUL_CAMPFIRE,
                    MAGMA_BLOCK,
                    SWEET_BERRY_BUSH,
                    POWDER_SNOW ->
                    true;
            default -> false;
        };
    }
}

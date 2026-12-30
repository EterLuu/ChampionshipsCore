package ink.ziip.championshipscore.platform.bukkit.minehunt;

import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Reserve safe positions before moving anyone. Every block read stays in one loaded chunk. */
public final class MineHuntScatter {
    public record Point(int x, int z) {}

    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final World world;
    private final MineHuntManifestPayload rules;
    private final Predicate<UUID> active;
    private final Map<UUID, Location> spawns = new ConcurrentHashMap<>();
    private final Set<UUID> placed = ConcurrentHashMap.newKeySet();
    private final Set<Point> occupied = new HashSet<>();
    private final int centerX;
    private final int centerZ;
    private final int limit;
    private volatile Location center;

    MineHuntScatter(
            Plugin plugin, World world, MineHuntManifestPayload rules, Predicate<UUID> active) {
        this.plugin = plugin;
        this.scheduler = new PlatformScheduler(plugin);
        this.world = world;
        this.rules = rules;
        this.active = active;
        var border = world.getWorldBorder();
        var origin = border.getCenter();
        centerX = origin == null ? 0 : origin.getBlockX();
        centerZ = origin == null ? 0 : origin.getBlockZ();
        limit = (int) Math.floor(border.getSize() / 2) - 1;
    }

    Location placedSpawn(UUID id) {
        return placed.contains(id) ? spawns.get(id).clone() : null;
    }

    Location spawn(UUID id) {
        var individual = spawns.get(id);
        if (!rules.hunters().contains(id)) return individual == null ? null : individual.clone();
        var fallback = center;
        if (fallback == null) return null;
        if (!Bukkit.isOwnedByCurrentRegion(fallback)) return fallback.clone();
        if (safeSpawn(fallback)) return fallback.clone();

        var point = new Point(fallback.getBlockX(), fallback.getBlockZ());
        var surface = surface(point, HeightMap.MOTION_BLOCKING, false);
        if (surface != null) return surface;
        if (individual != null
                && Bukkit.isOwnedByCurrentRegion(individual)
                && safeSpawn(individual)) return individual.clone();
        return fallback.clone();
    }

    private boolean safeSpawn(Location location) {
        int x = location.getBlockX(), z = location.getBlockZ();
        return world.isChunkLoaded(x >> 4, z >> 4)
                && safeGround(world.getBlockAt(x, location.getBlockY() - 1, z));
    }

    public static Point ring(
            RandomGenerator rng, MineHuntSettings s, int limit, int index, int count, int attempt) {
        return ring(rng, s, 0, 0, limit, index, count, attempt);
    }

    static Point ring(
            RandomGenerator rng,
            MineHuntSettings s,
            int originX,
            int originZ,
            int limit,
            int index,
            int count,
            int attempt) {
        double angle = (index + rng.nextDouble()) * Math.TAU / count;
        // If the assigned sector is all ocean, try the rest of the same ring.
        if (attempt >= 12) angle = rng.nextDouble() * Math.TAU;
        double distance =
                Math.clamp(
                        s.runnerRingRadius()
                                + rng.nextInt(-s.runnerRingJitter(), s.runnerRingJitter() + 1),
                        1,
                        limit);
        return offset(originX, originZ, angle, distance);
    }

    static Point offset(int x, int z, double angle, double distance) {
        return new Point(
                x + (int) Math.round(Math.cos(angle) * distance),
                z + (int) Math.round(Math.sin(angle) * distance));
    }

    private Point candidate(int index, int attempt) {
        var rng = ThreadLocalRandom.current();
        if (index < 0)
            return offset(
                    centerX, centerZ, rng.nextDouble() * Math.TAU, Math.min(limit, attempt * 4));
        if (index < rules.runners().size())
            return ring(
                    rng,
                    rules.settings(),
                    center.getBlockX(),
                    center.getBlockZ(),
                    limit,
                    index,
                    rules.runners().size(),
                    attempt);
        return offset(
                center.getBlockX(),
                center.getBlockZ(),
                rng.nextDouble() * Math.TAU,
                Math.sqrt(rng.nextDouble())
                        * Math.min(limit, rules.settings().hunterCenterScatterRadius()));
    }

    private CompletableFuture<Location> find(UUID id, int index, int attempt) {
        if (!active.test(id)) return CompletableFuture.failedFuture(new CancellationException());
        if (index >= rules.runners().size()
                && (rules.settings().hunterCenterScatterRadius() == 0 || attempt >= 48))
            return CompletableFuture.completedFuture(center.clone());
        if (attempt >= 48) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("No safe MineHunt spawn"));
        }
        var point = candidate(index, attempt);
        if (Math.abs(point.x - centerX) > limit
                || Math.abs(point.z - centerZ) > limit
                || occupied.contains(point)) return find(id, index, attempt + 1);
        var region = new Location(world, point.x, 0, point.z);
        return world.getChunkAtAsync(region)
                .thenCompose(
                        chunk -> {
                            if (!active.test(id)) throw new CancellationException();
                            // Folia can remove the asynchronous load ticket before the next
                            // region task runs. Consume an owned column in this callback.
                            if (Bukkit.isOwnedByCurrentRegion(region))
                                return CompletableFuture.completedFuture(surface(point, attempt));
                            return scheduler.supplyAt(
                                    region,
                                    () -> {
                                        if (!active.test(id)) throw new CancellationException();
                                        return surface(point, attempt);
                                    });
                        })
                .thenCompose(
                        location -> {
                            if (location == null) return find(id, index, attempt + 1);
                            occupied.add(point);
                            return CompletableFuture.completedFuture(location);
                        });
    }

    private Location surface(Point p, int attempt) {
        var heightMap =
                attempt < 32 ? HeightMap.MOTION_BLOCKING_NO_LEAVES : HeightMap.MOTION_BLOCKING;
        return surface(p, heightMap, attempt >= 40);
    }

    private Location surface(Point p, HeightMap heightMap, boolean allowPlatform) {
        if (!world.isChunkLoaded(p.x >> 4, p.z >> 4)) return null;
        int y = world.getHighestBlockYAt(p.x, p.z, heightMap);
        if (y <= world.getMinHeight() || y + 2 >= world.getMaxHeight()) return null;
        Block ground = world.getBlockAt(p.x, y, p.z);
        // An all-ocean seed can cover the entire configured ring. Keep the assigned
        // radius and give the frozen player solid footing after exhausting dry sites.
        if (allowPlatform
                && ground.getType() == Material.WATER
                && ground.getRelative(0, 1, 0).getType().isAir()
                && ground.getRelative(0, 2, 0).getType().isAir()) {
            ground.setType(Material.STONE, false);
        }
        return safeGround(ground) ? new Location(world, p.x + .5, y + 1.01, p.z + .5) : null;
    }

    private static boolean safeGround(Block ground) {
        if (!ground.getType().isSolid()
                || ground.isLiquid()
                || !ground.getRelative(0, 1, 0).getType().isAir()
                || !ground.getRelative(0, 2, 0).getType().isAir()) return false;
        return switch (ground.getType()) {
            case MAGMA_BLOCK, CACTUS, CAMPFIRE, SOUL_CAMPFIRE, POWDER_SNOW, SWEET_BERRY_BUSH ->
                    false;
            default -> true;
        };
    }

    CompletionStage<Void> prepare() {
        var players = new ArrayList<>(rules.runners());
        players.addAll(rules.hunters());
        if (limit < 1)
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("MineHunt border too small"));
        CompletableFuture<Void> chain =
                find(players.getFirst(), -1, 0).thenAccept(at -> center = at);
        for (int i = 0; i < players.size(); i++) {
            UUID id = players.get(i);
            int index = i;
            chain =
                    chain.thenCompose(
                            ignored -> find(id, index, 0).thenAccept(loc -> spawns.put(id, loc)));
        }
        return chain.thenCompose(
                ignored ->
                        CompletableFuture.allOf(
                                players.stream()
                                        .map(this::place)
                                        .toArray(CompletableFuture[]::new)));
    }

    private boolean connected(UUID id, Player player) {
        return active.test(id)
                && player.isOnline()
                && plugin.getServer().getPlayer(id) == player
                && !PlayerStateService.needsRespawn(player);
    }

    private CompletableFuture<Void> place(UUID id) {
        var at = spawns.get(id);
        Player player = plugin.getServer().getPlayer(id);
        if (player == null)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Missing player at scatter"));
        return world.getChunkAtAsync(at)
                .thenCompose(
                        chunk ->
                                scheduler.supplyEntity(
                                        player,
                                        () -> {
                                            if (!connected(id, player))
                                                throw new CancellationException();
                                            return SpectatorProtocolGateway.teleportAsync(
                                                    plugin, player, at.clone());
                                        }))
                .thenCompose(
                        future ->
                                future == null ? CompletableFuture.completedFuture(false) : future)
                .thenCompose(
                        ok ->
                                scheduler.supplyEntity(
                                        player,
                                        () -> finishPlacement(id, player, Boolean.TRUE.equals(ok))))
                .thenAccept(
                        placed -> {
                            if (!Boolean.TRUE.equals(placed))
                                throw new IllegalStateException("MineHunt teleport failed");
                        });
    }

    boolean finishPlacement(UUID id, Player player, boolean moved) {
        if (!moved || !connected(id, player) || player.getWorld() != world) return false;
        player.setGameMode(GameMode.SURVIVAL);
        if (player.getGameMode() != GameMode.SURVIVAL
                || !connected(id, player)
                || player.getWorld() != world) return false;
        player.leaveVehicle();
        player.closeInventory();
        player.getInventory().clear();
        player.setItemOnCursor(null);
        PlayerStateService.clearEffects(player);
        PlayerStateService.disableFlight(player);
        player.setInvulnerable(false);
        player.setCollidable(true);
        PlayerStateService.resetVitals(player);
        PlayerStateService.resetExperience(player);
        if (player.getGameMode() != GameMode.SURVIVAL) return false;
        placed.add(id);
        return true;
    }
}

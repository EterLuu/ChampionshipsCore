package ink.ziip.championshipscore.platform.bukkit.world.generation;

import static org.junit.jupiter.api.Assertions.*;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;

import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

class SafeScatterServiceTest {
    @Test
    void reportsRejectedFailedAndRetiredConnectionsOnlyAfterTheGroupFinishes() {
        var f = new Fixture();
        var success = new CompletableFuture<Boolean>();
        var placed = f.player(success);
        var rejected = f.player(CompletableFuture.completedFuture(false));
        var failed = f.player(CompletableFuture.failedFuture(new IllegalStateException("test")));
        var retired = f.player(null);
        var callbacks = new ArrayList<List<Player>>();
        f.service.scatterWithResult(
                f.world, List.of(placed, rejected, failed, retired), 6, 0, 8, callbacks::add);
        assertTrue(callbacks.isEmpty());
        success.complete(true);
        assertEquals(1, callbacks.size());
        var unplaced = callbacks.getFirst();
        assertEquals(3, unplaced.size());
        assertSame(rejected, unplaced.get(0));
        assertSame(failed, unplaced.get(1));
        assertSame(retired, unplaced.get(2));
        assertEquals(1, f.resets.size());
        assertSame(placed, f.resets.getFirst());
    }

    @Test
    void aSynchronouslyRejectedChunkRequestStillSettlesEverySlot() {
        var f = new Fixture();
        f.rejectChunk = true;
        var callbacks = new ArrayList<List<Player>>();
        var first = f.player(CompletableFuture.completedFuture(true));
        var second = f.player(CompletableFuture.completedFuture(true));
        f.service.scatterWithResult(f.world, List.of(first, second), 6, 0, 8, callbacks::add);
        assertEquals(1, callbacks.size());
        assertEquals(2, callbacks.getFirst().size());
        assertSame(first, callbacks.getFirst().get(0));
        assertSame(second, callbacks.getFirst().get(1));
        assertTrue(f.resets.isEmpty());
    }

    @Test
    void cancellationDuringATeleportNeverResumesThePreviousRound() {
        var f = new Fixture();
        var success = new CompletableFuture<Boolean>();
        var callbacks = new ArrayList<List<Player>>();
        f.service.scatterWithResult(f.world, List.of(f.player(success)), 6, 0, 8, callbacks::add);
        f.service.cancelPending();
        success.complete(true);
        assertTrue(callbacks.isEmpty());
        assertTrue(f.resets.isEmpty());
    }

    @Test
    void ringAndDiscSpendOneSearchBudgetPerPlayerEvenWhenOnlySpawnIsUsable() {
        for (int jitter : List.of(32, 0)) {
            var f = new Fixture();
            f.unsafe = true;
            var players =
                    List.of(
                            f.player(CompletableFuture.completedFuture(true)),
                            f.player(CompletableFuture.completedFuture(true)));
            var callbacks = new ArrayList<List<Player>>();
            f.service.scatterWithResult(f.world, players, 180, jitter, 3, callbacks::add);
            assertEquals(List.of(List.of()), callbacks);
            assertEquals(2, f.resets.size());
            assertEquals(6, f.candidates, "jitter=" + jitter);
        }
    }

    @Test
    void aWorkerAttemptInspectsOnlyItsLoadedChunkAndNeverUsesTheSharedSpawn() {
        var f = new Fixture();
        f.emptyOverworld = true;
        assertNull(f.service.findSafeLocationInChunk(f.world, -17, 3).join());
        assertEquals(1, f.candidates);
        assertEquals(0, f.otherChunks);
        assertEquals(256, f.columns.size());
        assertTrue(
                f.columns.stream()
                        .allMatch(
                                column ->
                                        column.getFirst() >> 4 == -17
                                                && column.getLast() >> 4 == 3));
        f.service.cancelPending();
        assertTrue(f.service.findSafeLocationInChunk(f.world, -17, 3).isCompletedExceptionally());
        assertEquals(1, f.candidates);
    }

    @Test
    void aRejectedChunkIsAServiceFailureNotATerrainMiss() {
        var f = new Fixture();
        f.rejectChunk = true;
        var failed = f.service.findSafeLocationInChunk(f.world, -17, 3);
        assertTrue(failed.isCompletedExceptionally());
        assertEquals(1, f.candidates);
        assertEquals(0, f.otherChunks);
    }

    private static final class Fixture {
        final Map<UUID, Player> online = new HashMap<>();
        final List<Player> resets = new ArrayList<>();
        final Set<List<Integer>> columns = new HashSet<>();
        boolean emptyOverworld;
        boolean rejectChunk;
        boolean unsafe;
        int candidates;
        int otherChunks;
        final World world =
                proxy(
                        World.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getName" -> "bingo";
                                    case "getSpawnLocation" -> new Location((World) p, 0, 64, 0);
                                    case "getEnvironment" ->
                                            emptyOverworld
                                                    ? World.Environment.NORMAL
                                                    : World.Environment.NETHER;
                                    case "getHighestBlockYAt" -> {
                                        columns.add(List.of((int) a[0], (int) a[1]));
                                        yield -1;
                                    }
                                    case "getMinHeight" -> 0;
                                    case "getMaxHeight" -> 8;
                                    case "getChunkAtAsync" -> {
                                        if (((Location) a[0]).getY() == 0) candidates++;
                                        else otherChunks++;
                                        if (unsafe || emptyOverworld)
                                            yield CompletableFuture.completedFuture(null);
                                        if (rejectChunk)
                                            throw new IllegalStateException("World unloaded");
                                        yield ((Location) a[0]).getY() == 0
                                                ? CompletableFuture.failedFuture(
                                                        new IllegalStateException(
                                                                "Use spawn fallback"))
                                                : CompletableFuture.completedFuture(null);
                                    }
                                    default -> throw new AssertionError(m.getName());
                                });
        final SafeScatterService service;

        Fixture() {
            InvocationHandler run =
                    (p, m, a) -> {
                        assertEquals("execute", m.getName());
                        ((Runnable) a[a.length - 1]).run();
                        return null;
                    };
            var global = proxy(GlobalRegionScheduler.class, run);
            var region = proxy(RegionScheduler.class, run);
            Server server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> online.get(a[0]);
                                        case "getGlobalRegionScheduler" -> global;
                                        case "getRegionScheduler" -> region;
                                        default -> throw new AssertionError(m.getName());
                                    });
            var logger = Logger.getAnonymousLogger();
            logger.setUseParentHandlers(false);
            var plugin =
                    proxy(
                            Plugin.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getServer" -> server;
                                        case "getLogger" -> logger;
                                        case "isEnabled" -> true;
                                        default -> throw new AssertionError(m.getName());
                                    });
            service = new SafeScatterService(plugin);
        }

        Player player(CompletableFuture<Boolean> teleport) {
            UUID id = UUID.randomUUID();
            var scheduler =
                    proxy(
                            EntityScheduler.class,
                            (p, m, a) -> {
                                assertEquals("execute", m.getName());
                                if (teleport == null) return false;
                                ((Runnable) a[1]).run();
                                return true;
                            });
            var player =
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getName" -> id.toString();
                                        case "getUniqueId" -> id;
                                        case "isOnline" -> true;
                                        case "getScheduler" -> scheduler;
                                        case "teleportAsync" -> teleport;
                                        case "setFallDistance" -> {
                                            resets.add((Player) p);
                                            yield null;
                                        }
                                        case "setFireTicks" -> null;
                                        default -> throw new AssertionError(m.getName());
                                    });
            online.put(id, player);
            return player;
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

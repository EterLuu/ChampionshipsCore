package ink.ziip.championshipscore.worker.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

class WorkerTeamScatterServiceTest {
    @Test
    void sixtyFourPlayersReceiveExactlySixteenTeamDestinations() {
        AtomicInteger searches = new AtomicInteger();
        Map<Player, Location> targets = new HashMap<>();
        WorkerTeamScatterService service =
                new WorkerTeamScatterService(
                        (world, area) -> {
                            searches.incrementAndGet();
                            return CompletableFuture.completedFuture(location(area));
                        },
                        (player, destination) -> {
                            targets.put(player, destination.clone());
                            // The teleport adapter cannot mutate the cached destination for other
                            // teammates.
                            destination.add(100, 0, 100);
                            return CompletableFuture.completedFuture(true);
                        });
        service.prepareAsync(null, IntStream.range(0, 16).boxed().toList(), 32).join();

        for (int team = 0; team < 16; team++) {
            Location first = null;
            for (int member = 0; member < 4; member++) {
                Player player = player(UUID.randomUUID(), true);
                service.teleportAsync(player, team).join();
                assertTrue(service.hasPlacedPlayer(player.getUniqueId()));
                if (first == null) first = targets.get(player);
                else assertEquals(first, targets.get(player));
            }
        }
        assertEquals(16, searches.get());
        assertEquals(16, targets.values().stream().distinct().count());
        assertEquals(64, targets.size());
    }

    @Test
    void pendingArrivalsShareTheTeamSearchAndDuplicateEntityRequestsShareTheTeleport() {
        CompletableFuture<Location> location = new CompletableFuture<>();
        CompletableFuture<Boolean> accepted = new CompletableFuture<>();
        AtomicInteger teleports = new AtomicInteger();
        WorkerTeamScatterService service =
                new WorkerTeamScatterService(
                        (world, area) -> location,
                        (player, destination) -> {
                            teleports.incrementAndGet();
                            return accepted;
                        });
        CompletableFuture<Void> prepared = service.prepareAsync(null, List.of(42), 32);
        Player player = player(UUID.randomUUID(), true);
        CompletableFuture<Void> first = service.teleportAsync(player, 42);
        CompletableFuture<Void> duplicate = service.teleportAsync(player, 42);
        assertFalse(prepared.isDone());
        assertFalse(first.isDone());
        assertEquals(0, teleports.get());

        location.complete(new Location(null, 123.5, 70, -456.5));
        assertTrue(prepared.isDone());
        assertFalse(first.isDone());
        assertEquals(1, teleports.get());
        accepted.complete(true);
        first.join();
        duplicate.join();
        service.teleportAsync(player(player.getUniqueId(), true), 42).join();
        assertEquals(2, teleports.get());
    }

    @Test
    void aReplacementConnectionNeverSharesThePendingTeleportOfItsPredecessor() {
        var id = UUID.randomUUID();
        var first = player(id, true);
        var replacement = player(id, true);
        var pending = new CompletableFuture<Boolean>();
        var attempts = new AtomicInteger();
        var service =
                new WorkerTeamScatterService(
                        (world, area) -> CompletableFuture.completedFuture(location(area)),
                        (entity, destination) -> {
                            attempts.incrementAndGet();
                            return entity == first
                                    ? pending
                                    : CompletableFuture.completedFuture(true);
                        });
        service.prepareAsync(null, List.of(1), 32).join();
        var old = service.teleportAsync(first, 1);
        var latest = service.teleportAsync(replacement, 1);
        assertEquals(2, attempts.get());
        assertTrue(latest.isDone());
        latest.join();
        assertTrue(service.hasPlacedPlayer(id));
        pending.complete(true);
        old.join();
    }

    @Test
    void retiredConnectionCannotClaimPlacementOrAbortTheBatch() {
        for (var outcome : List.of("success", "rejected", "retired")) {
            var current = new java.util.concurrent.atomic.AtomicBoolean(true);
            Player player = player(UUID.randomUUID(), true);
            var pending = new CompletableFuture<Boolean>();
            var service =
                    new WorkerTeamScatterService(
                            (world, area) -> CompletableFuture.completedFuture(location(area)),
                            (entity, destination) -> pending);
            service.prepareAsync(null, List.of(1), 32).join();
            var placement = service.teleportAsync(player, 1, current::get);
            current.set(false);
            if (outcome.equals("retired"))
                pending.completeExceptionally(new IllegalStateException("retired"));
            else pending.complete(outcome.equals("success"));
            placement.join();
            assertFalse(service.hasPlacedPlayer(player.getUniqueId()));
        }
    }

    @Test
    void cancellationFencesAnAlreadyDispatchedTeleport() {
        var pending = new CompletableFuture<Boolean>();
        var service =
                new WorkerTeamScatterService(
                        (world, area) -> CompletableFuture.completedFuture(location(area)),
                        (entity, destination) -> pending);
        service.prepareAsync(null, List.of(1), 32).join();
        var player = player(UUID.randomUUID(), true);
        var placement = service.teleportAsync(player, 1);
        service.cancelPending();
        pending.complete(true);
        assertFalse(service.hasPlacedPlayer(player.getUniqueId()));
        assertTrue(placement.isDone());
    }

    @Test
    void limitsConcurrentTerrainSearchesAndWaitsForEveryTeam() {
        List<CompletableFuture<Location>> searches = new ArrayList<>();
        AtomicInteger active = new AtomicInteger();
        WorkerTeamScatterService service =
                new WorkerTeamScatterService(
                        (world, area) -> {
                            assertTrue(active.incrementAndGet() <= 4);
                            CompletableFuture<Location> result = new CompletableFuture<>();
                            searches.add(result);
                            return result;
                        },
                        (player, target) -> CompletableFuture.completedFuture(true));
        CompletableFuture<Void> prepared =
                service.prepareAsync(null, IntStream.range(0, 16).boxed().toList(), 32);
        assertEquals(4, searches.size());
        for (int index = 0; index < 16; index++) {
            assertFalse(prepared.isDone());
            active.decrementAndGet();
            searches.get(index).complete(new Location(null, index, 70, index));
        }
        prepared.join();
        assertEquals(16, searches.size());
        assertEquals(0, active.get());
    }

    @Test
    void aWholeUnsafeCornerCannotAbortTeamsWithSafeUnusedTerritoryElsewhere() {
        var attempts = new AtomicInteger();
        var service =
                new WorkerTeamScatterService(
                        (world, area) -> {
                            attempts.incrementAndGet();
                            boolean ocean = area.minX() >= 3504 && area.maxZ() <= -3505;
                            return CompletableFuture.completedFuture(ocean ? null : location(area));
                        },
                        (player, destination) -> CompletableFuture.completedFuture(true));
        service.prepareAsync(null, IntStream.range(0, 16).boxed().toList(), 32).join();
        assertTrue(attempts.get() > 16);
    }

    @Test
    void aFailedTerrainOperationIsNotRetriedAsAnUnsafeColumn() {
        var requests = new AtomicInteger();
        var service =
                new WorkerTeamScatterService(
                        (world, area) -> {
                            requests.incrementAndGet();
                            return CompletableFuture.failedFuture(
                                    new IllegalStateException("unloaded"));
                        },
                        (player, destination) -> CompletableFuture.completedFuture(true));
        assertThrows(
                CompletionException.class,
                () -> service.prepareAsync(null, List.of(1, 2), 5).join());
        assertTrue(requests.get() <= 2);
    }

    @Test
    void terrainMissesYieldToTeamsStillWaitingForTheirFirstAttempt() {
        List<WorkerScatterPlan.SearchArea> candidates = new ArrayList<>();
        var service =
                new WorkerTeamScatterService(
                        (world, chunk) -> {
                            candidates.add(chunk);
                            return CompletableFuture.completedFuture(
                                    candidates.size() < 17 ? null : location(chunk));
                        },
                        (player, destination) -> CompletableFuture.completedFuture(true));
        service.prepareAsync(null, IntStream.range(0, 16).boxed().toList(), 32).join();
        var firstRound = candidates.subList(0, 16);
        for (int i = 0; i < 16; i++)
            for (int j = 0; j < i; j++)
                assertTrue(firstRound.get(i).separated(firstRound.get(j), 1900));
    }

    @Test
    void manySynchronousMissesAreBoundedWithoutRecursiveCallbacks() {
        var requests = new AtomicInteger();
        var service =
                new WorkerTeamScatterService(
                        (world, chunk) -> {
                            requests.incrementAndGet();
                            return CompletableFuture.completedFuture(null);
                        },
                        (player, destination) -> CompletableFuture.completedFuture(true));
        assertThrows(
                CompletionException.class,
                () -> service.prepareAsync(null, List.of(1), 5000).join());
        assertEquals(5000, requests.get());
    }

    @Test
    void allAttemptsShareOneBudgetAndNeverReuseChunksOrMoveAnyoneOnFailure() {
        for (int tries : List.of(1, 2, 3, 5, 8, 16, 32, 40)) {
            var chunks = new java.util.HashSet<WorkerScatterPlan.SearchArea>();
            var service =
                    new WorkerTeamScatterService(
                            (world, area) -> {
                                assertTrue(chunks.add(area));
                                return CompletableFuture.completedFuture(null);
                            },
                            (player, destination) -> {
                                throw new AssertionError("unsafe fallback");
                            });
            assertThrows(
                    CompletionException.class,
                    () ->
                            service.prepareAsync(
                                            null, IntStream.range(0, 16).boxed().toList(), tries)
                                    .join());
            assertEquals(16 * tries, chunks.size());
        }
    }

    @Test
    void failedSearchOrRejectedTeleportDoesNotCountAsSuccessfulPlacement() {
        WorkerTeamScatterService failed =
                new WorkerTeamScatterService(
                        (world, area) ->
                                CompletableFuture.failedFuture(
                                        new IllegalStateException("No safe terrain")),
                        (player, target) -> {
                            throw new AssertionError("Must not fall back to shared spawn");
                        });
        assertThrows(
                CompletionException.class, () -> failed.prepareAsync(null, List.of(0), 32).join());
        Player player = player(UUID.randomUUID(), true);
        assertThrows(CompletionException.class, () -> failed.teleportAsync(player, 0).join());
        assertFalse(failed.hasPlacedPlayer(player.getUniqueId()));

        WorkerTeamScatterService rejected =
                new WorkerTeamScatterService(
                        (world, area) -> CompletableFuture.completedFuture(location(area)),
                        (entity, target) -> CompletableFuture.completedFuture(false));
        rejected.prepareAsync(null, List.of(0), 32).join();
        assertThrows(CompletionException.class, () -> rejected.teleportAsync(player, 0).join());
        assertFalse(rejected.hasPlacedPlayer(player.getUniqueId()));
        rejected.teleportAsync(player(UUID.randomUUID(), false), 0).join();
    }

    @Test
    void cancellationCompletesPendingSearchesAndPreventsLateTeleports() {
        CompletableFuture<Location> search = new CompletableFuture<>();
        WorkerTeamScatterService service =
                new WorkerTeamScatterService(
                        (world, area) -> search,
                        (player, target) -> {
                            throw new AssertionError("Cancelled match cannot teleport");
                        });
        CompletableFuture<Void> prepared = service.prepareAsync(null, List.of(0, 1, 2, 3, 4), 32);
        CompletableFuture<Void> arrival = service.teleportAsync(player(UUID.randomUUID(), true), 0);
        service.cancelPending();
        assertTrue(prepared.isCompletedExceptionally());
        assertTrue(arrival.isCompletedExceptionally());
        search.complete(new Location(null, 0, 70, 0));
        assertTrue(
                service.teleportAsync(player(UUID.randomUUID(), true), 0)
                        .isCompletedExceptionally());
    }

    private static Location location(WorkerScatterPlan.SearchArea area) {
        return new Location(
                null, (area.minX() + area.maxX()) / 2.0, 70, (area.minZ() + area.maxZ()) / 2.0);
    }

    private static Player player(UUID uuid, boolean online) {
        return (Player)
                Proxy.newProxyInstance(
                        Player.class.getClassLoader(),
                        new Class<?>[] {Player.class},
                        (proxy, method, arguments) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> uuid;
                                    case "isOnline" -> online;
                                    case "equals" ->
                                            arguments[0] instanceof Player other
                                                    && uuid.equals(other.getUniqueId());
                                    case "hashCode" -> uuid.hashCode();
                                    case "toString" -> uuid.toString();
                                    default ->
                                            throw new AssertionError(
                                                    "Unexpected player access: "
                                                            + method.getName());
                                });
    }
}

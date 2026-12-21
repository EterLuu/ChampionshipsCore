package ink.ziip.championshipscore.platform.bukkit.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.world.portal.MultiWorldPortalRouter;
import ink.ziip.championshipscore.platform.bukkit.world.portal.PaperPortalBackend;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.bukkit.*;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

class ManagedWorldSlotTest {
    @Test
    void portalLeaseIsBoundToOneMatchAndOneGeneration() {
        var next = new java.util.concurrent.atomic.AtomicInteger();
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        border -> CompletableFuture.completedFuture(triad(next.incrementAndGet())),
                        old -> {});
        slot.promote().toCompletableFuture().join();
        var first = slot.active();
        assertNull(slot.passage(first.end()));
        var release = slot.openPortals(first, (e, f, t) -> {});
        assertFalse(slot.awaitReady().toCompletableFuture().join());
        assertSame(first, slot.passage(first.nether()).worlds());
        release.run();
        assertNull(slot.passage(first.overworld()));
        slot.openPortals(first, (e, f, t) -> {});
        release.run();
        assertNotNull(slot.passage(first.overworld()));
        slot.promote().toCompletableFuture().join();
        assertNull(slot.passage(first.end()));
        assertNull(slot.passage(slot.active().end()));
        assertThrows(IllegalStateException.class, () -> slot.openPortals(first, (e, f, t) -> {}));
    }

    private static final WorldBorderSpec SPEC = WorldBorderSpec.defaults(GameType.MINEHUNT);

    static WorldTriad triad(long gen) {
        var names = WorldTriad.names("minehunt", gen);
        List<World> worlds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            var world = mock(World.class);
            when(world.getName()).thenReturn(names.get(i));
            when(world.getUID()).thenReturn(UUID.randomUUID());
            when(world.getEnvironment()).thenReturn(WorldTriad.ENVIRONMENTS.get(i));
            when(world.getSeed()).thenReturn(gen);
            when(world.getWorldBorder()).thenReturn(mock(WorldBorder.class));
            worlds.add(world);
        }
        return new WorldTriad("minehunt", gen, gen, worlds.get(0), worlds.get(1), worlds.get(2));
    }

    @Test
    void idleSlotBuildsOnlyOnceAndAppliesNewBordersWithoutBuilding() {
        var builds = new ArrayList<WorldBorderSpec>();
        var change = new WorldBorderSpec(7000, 2400, 4500, 480, 220, 48);
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        spec -> {
                            builds.add(spec);
                            return CompletableFuture.completedFuture(triad(builds.size()));
                        },
                        old -> assertEquals(1, old.generation()));
        slot.promote().toCompletableFuture().join();
        assertTrue(slot.ready());
        var active = slot.active();
        slot.configure(change);
        slot.configure(change);
        assertEquals(List.of(SPEC), builds);
        assertSame(active, slot.active());
        verify(active.overworld().getWorldBorder()).setSize(7000);
        verify(active.nether().getWorldBorder()).setSize(2400);
        verify(active.end().getWorldBorder()).setSize(4500);
        slot.promote().toCompletableFuture().join();
        assertEquals(List.of(SPEC, change), builds);
        assertEquals(2, slot.active().generation());
    }

    @Test
    void changesDuringMatchAndPromotionAreReservedForTheNextBuild() {
        var specs = new ArrayList<WorldBorderSpec>();
        var builds = new ArrayList<CompletableFuture<WorldTriad>>();
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        spec -> {
                            specs.add(spec);
                            builds.add(new CompletableFuture<>());
                            return builds.getLast();
                        },
                        old -> {});
        var first = triad(1);
        slot.promote();
        builds.getFirst().complete(first);
        var change = new WorldBorderSpec(7000, 2400, 4500, 480, 220, 48);
        slot.openPortals(first, (e, f, t) -> {});
        slot.configure(change);
        var promotion = slot.promote().toCompletableFuture();
        var ready = slot.awaitReady().toCompletableFuture();
        slot.configure(SPEC);
        for (var world : first.worlds()) verifyNoInteractions(world.getWorldBorder());
        assertEquals(List.of(SPEC, change), specs);
        assertFalse(promotion.isDone());
        assertFalse(ready.isDone());
        assertThrows(IllegalStateException.class, () -> slot.openPortals(first, (e, f, t) -> {}));
        builds.getLast().complete(triad(2));
        promotion.join();
        assertTrue(ready.join());
        slot.promote();
        assertEquals(List.of(SPEC, change, SPEC), specs);
    }

    @Test
    void promotionIsExclusiveAndRequiresThreeFreshDimensions() {
        var builds = new ArrayList<CompletableFuture<WorldTriad>>();
        var retired = new ArrayList<WorldTriad>();
        var specs = new ArrayList<WorldBorderSpec>();
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        border -> {
                            specs.add(border);
                            var f = new CompletableFuture<WorldTriad>();
                            builds.add(f);
                            return f;
                        },
                        retired::add);
        var first = slot.promote().toCompletableFuture();
        var second = slot.promote().toCompletableFuture();
        assertEquals(1, builds.size());
        var one = triad(1);
        builds.getFirst().complete(one);
        assertTrue(first.isDone() && second.isDone());
        assertSame(one, slot.active());
        assertEquals(1, builds.size());
        var change = new WorldBorderSpec(5000, 3000, 5000, 256, 128, 64);
        slot.configure(change);
        var pending = slot.promote().toCompletableFuture();
        assertSame(one, slot.active());
        assertTrue(retired.isEmpty());
        var two = triad(2);
        builds.get(1).complete(two);
        pending.join();
        assertSame(two, slot.active());
        assertEquals(List.of(one), retired);
        assertEquals(change, specs.getLast());
        var overlap = triad(3);
        UUID reused = two.end().getUID();
        when(overlap.end().getUID()).thenReturn(reused);
        assertEquals(2, builds.size());
        var conflict = slot.promote().toCompletableFuture();
        builds.get(2).complete(overlap);
        assertThrows(CompletionException.class, conflict::join);
        assertFalse(slot.ready());
        assertEquals(List.of(one), retired);
        assertSame(two, slot.active());
    }

    @Test
    void replacementFailureKeepsActiveAndShutdownCancelsPending() {
        var builds = new ArrayList<CompletableFuture<WorldTriad>>();
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        border -> {
                            var f = new CompletableFuture<WorldTriad>();
                            builds.add(f);
                            return f;
                        },
                        t -> fail());
        slot.promote();
        var one = triad(1);
        builds.getFirst().complete(one);
        var waiting = slot.promote().toCompletableFuture();
        builds.get(1).completeExceptionally(new IOException());
        assertTrue(waiting.isCompletedExceptionally());
        assertFalse(slot.ready());
        assertThrows(IllegalStateException.class, () -> slot.openPortals(one, (e, f, t) -> {}));
        assertSame(one, slot.active());
        var retry = slot.promote().toCompletableFuture();
        slot.stop();
        builds.get(2).complete(triad(2));
        assertTrue(retry.isCompletedExceptionally());
        assertTrue(slot.promote().toCompletableFuture().isCompletedExceptionally());
        assertEquals(3, builds.size());
        assertSame(one, slot.active());
    }

    @Test
    void synchronousSchedulerFailureAllowsRetry() {
        var ready = triad(2);
        var count = new java.util.concurrent.atomic.AtomicInteger();
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        border -> {
                            if (count.incrementAndGet() == 1)
                                throw new RejectedExecutionException();
                            return CompletableFuture.completedFuture(ready);
                        },
                        t -> fail());
        assertTrue(slot.promote().toCompletableFuture().isCompletedExceptionally());
        slot.promote().toCompletableFuture().join();
        assertSame(ready, slot.active());
    }

    @Test
    void validatesNamesSeedAndAllBorders() {
        assertThrows(IllegalArgumentException.class, () -> WorldTriad.names("../bad", 1));
        var t = triad(1);
        t.borders(SPEC);
        verify(t.overworld().getWorldBorder()).setSize(6000);
        verify(t.nether().getWorldBorder()).setSize(2000);
        verify(t.end().getWorldBorder()).setSize(4000);
        for (var w : t.worlds()) verify(w.getWorldBorder()).setCenter(0, 0);
        assertThrows(
                IllegalArgumentException.class,
                () -> new WorldTriad("minehunt", 1, 5, t.overworld(), t.nether(), t.end()));
    }

    @Test
    void portalsNeverCrossGenerations() {
        var t = triad(1);
        assertSame(
                t.nether(),
                MultiWorldPortalRouter.destination(t, t.overworld(), PortalType.NETHER));
        assertSame(
                t.overworld(),
                MultiWorldPortalRouter.destination(t, t.nether(), PortalType.NETHER));
        assertSame(t.end(), MultiWorldPortalRouter.destination(t, t.overworld(), PortalType.ENDER));
        assertSame(t.overworld(), MultiWorldPortalRouter.destination(t, t.end(), PortalType.ENDER));
        assertSame(t.end(), MultiWorldPortalRouter.destination(t, t.end(), PortalType.END_GATEWAY));
        assertNull(MultiWorldPortalRouter.destination(t, t.end(), PortalType.NETHER));
        assertNull(MultiWorldPortalRouter.destination(t, triad(2).overworld(), PortalType.NETHER));
        assertNull(MultiWorldPortalRouter.destination(null, t.overworld(), PortalType.NETHER));
        assertEquals(10, PaperPortalBackend.scale(80, true, 2000));
        assertEquals(-80, PaperPortalBackend.scale(-10, false, 6000));
        assertEquals(2984, PaperPortalBackend.scale(900, false, 6000));
        assertEquals(-984, PaperPortalBackend.scale(-20000, true, 2000));
    }

    @Test
    void preparationPortalOpenAndExplicitResetInvalidateOncePerGeneration() {
        var used = new ArrayList<WorldTriad>();
        var next = new java.util.concurrent.atomic.AtomicInteger();
        var slot =
                new ManagedWorldSlot(
                        SPEC,
                        spec -> CompletableFuture.completedFuture(triad(next.incrementAndGet())),
                        old -> {},
                        used::add);
        slot.promote().toCompletableFuture().join();
        var first = slot.active();
        slot.markUsed(null);
        slot.markUsed(triad(1));
        assertTrue(used.isEmpty());
        slot.markUsed(first);
        slot.markUsed(first);
        slot.openPortals(first, (e, f, t) -> {});
        assertEquals(List.of(first), used);
        slot.promote().toCompletableFuture().join();
        var second = slot.active();
        slot.markUsed(first);
        slot.openPortals(second, (e, f, t) -> {});
        assertEquals(List.of(first, second), used);
        slot.promote().toCompletableFuture().join();
        var third = slot.active();
        slot.promote().toCompletableFuture().join();
        assertEquals(List.of(first, second, third), used);
        slot.stop();
        assertEquals(3, used.size());
    }
}

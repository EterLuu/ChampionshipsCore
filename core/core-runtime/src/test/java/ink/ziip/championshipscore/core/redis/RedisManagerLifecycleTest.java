package ink.ziip.championshipscore.core.redis;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.redis.sync.DatabaseSyncDomain;
import ink.ziip.championshipscore.core.vote.VotePoolOverride;
import ink.ziip.championshipscore.redis.*;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestObjects;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

class RedisManagerLifecycleTest {
    @Test
    void eventReconciliationRefreshesChangedPoolOnMainThreadOnly() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.isEnabled()).thenReturn(true);
        var manager = new RedisManager(plugin);
        var pool = plugin.getVotePoolStore();
        var restricted = new VotePoolOverride(true, List.of(GameTypeEnum.TNTRun));
        when(pool.load()).thenReturn(VotePoolOverride.ALL, restricted);
        when(plugin.getEventStateStore().load()).thenReturn(null);
        when(plugin.getRankManager().refreshFromDatabase())
                .thenReturn(CompletableFuture.completedFuture(null));
        when(plugin.getDatabaseManager().query(any()))
                .thenAnswer(
                        call ->
                                CompletableFuture.completedFuture(
                                        call.getArgument(0, Supplier.class).get()));
        var reload = RedisManager.class.getDeclaredMethod("reloadEvent", long.class, boolean.class);
        reload.setAccessible(true);
        for (boolean reconcile : List.of(false, true))
            ((CompletionStage<?>) reload.invoke(manager, 0L, reconcile))
                    .toCompletableFuture()
                    .join();
        verify(pool, times(2)).reloadFromDatabase();
        var scheduled = ArgumentCaptor.forClass(Runnable.class);
        verify(plugin.getServer().getScheduler()).runTask(eq(plugin), scheduled.capture());
        verify(plugin.getVoteManager(), never()).ballotInputsChanged();
        scheduled.getValue().run();
        verify(plugin.getVoteManager()).ballotInputsChanged();
        ((AtomicLong) field(manager, "lifecycleGeneration")).incrementAndGet();
        scheduled.getValue().run();
        verify(plugin.getVoteManager()).ballotInputsChanged();
    }

    @Test
    void outageReconciliationKeepsPendingInvalidations() throws Exception {
        RedisManager manager = new RedisManager(null);
        set(manager, "configuredEnabled", true);
        manager.publishDatabaseChange("pending", DatabaseSyncDomain.RANK);
        Queue<?> pending = (Queue<?>) field(manager, "pendingPublications");
        assertEquals(1, pending.size());
        var flush = RedisManager.class.getDeclaredMethod("flushPendingPublications");
        flush.setAccessible(true);
        flush.invoke(manager);
        assertEquals(1, pending.size(), "No connected publisher must not consume the queue");
    }

    @Test
    void unloadFailsReadinessAndRejectsFurtherPublications() throws Exception {
        RedisManager manager = new RedisManager(null);
        set(manager, "configuredEnabled", true);
        var waiting = manager.whenReady().toCompletableFuture();
        manager.publishDatabaseChange("before-stop", DatabaseSyncDomain.RANK);
        manager.unload();
        assertTrue(waiting.isCompletedExceptionally());
        assertFalse(manager.isReady());
        manager.publishDatabaseChange("after-stop", DatabaseSyncDomain.RANK);
        assertTrue(((Queue<?>) field(manager, "pendingPublications")).isEmpty());
    }

    @Test
    void oldConnectionCompletionCannotResetNewAttempt() throws Exception {
        RedisManager manager = new RedisManager(null);
        ((AtomicLong) field(manager, "lifecycleGeneration")).set(2);
        AtomicBoolean connecting = (AtomicBoolean) field(manager, "connecting");
        connecting.set(true);
        var finish =
                java.util.Arrays.stream(RedisManager.class.getDeclaredMethods())
                        .filter(method -> method.getName().equals("finishConnectionAttempt"))
                        .findFirst()
                        .orElseThrow();
        finish.setAccessible(true);
        finish.invoke(manager, 1L, null, null, null, null);
        assertTrue(connecting.get());
        assertFalse(manager.isReady());
        assertFalse(manager.whenReady().toCompletableFuture().isDone());
        manager.unload();
    }

    private static Object field(RedisManager manager, String name) throws Exception {
        return TestObjects.field(RedisManager.class, name).get(manager);
    }
}

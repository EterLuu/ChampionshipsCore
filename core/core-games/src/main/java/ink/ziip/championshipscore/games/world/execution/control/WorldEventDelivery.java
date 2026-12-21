package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.core.game.world.RemoteWorldInbox;
import ink.ziip.championshipscore.core.game.world.RemoteWorldInbox.Delivery;
import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchState;

import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/** One ordered inbox. Late terminal delivery drains even after the scheduler has stopped. */
public final class WorldEventDelivery {
    private final RemoteWorldInbox inbox = new RemoteWorldInbox();
    private final RemoteWorldMatch owner;
    private final WorldReleaseBarrier release;
    private final Supplier<PlatformScheduler> scheduler;
    private final Function<Delivery, CompletionStage<Boolean>> applyNext;
    private final BooleanSupplier enabled;
    private final java.util.function.BiFunction<MatchEvent, RemoteWorldMatch, CompletionStage<Void>>
            commit;
    private volatile long lastActivityMillis = System.currentTimeMillis();

    /** Latest worker heartbeat online count; -1 means no valid heartbeat has arrived yet. */
    private volatile int remoteOnlineParticipantCount = -1;

    public WorldEventDelivery(
            RemoteWorldMatch owner,
            WorldReleaseBarrier release,
            BiFunction<MatchEvent, RemoteWorldMatch, CompletionStage<Void>> commit,
            Supplier<PlatformScheduler> scheduler,
            Function<Delivery, CompletionStage<Boolean>> applyNext,
            BooleanSupplier enabled) {
        this.owner = owner;
        this.release = release;
        this.commit = commit;
        this.scheduler = scheduler;
        this.applyNext = applyNext;
        this.enabled = enabled;
    }

    public long lastActivityMillis() {
        return lastActivityMillis;
    }

    public Delivery applying() {
        return inbox.applying();
    }

    public boolean failedCommit() {
        return inbox.failedCommit();
    }

    public CompletionStage<Boolean> receive(MatchEvent event) {
        return inbox.receive(event, this::dispatch);
    }

    private void dispatch(Delivery delivery) {
        var event = delivery.event();
        boolean terminal;
        synchronized (owner) {
            if (inbox.applying() != delivery) return;
            release.observed(event);
            terminal = owner.state().terminal();
        }
        try {
            // Once terminal, only RELEASED has a remaining effect. Neither sequencing nor the
            // release barrier needs the Bukkit scheduler, which may already be disabled.
            if (terminal) drain(delivery);
            else
                scheduler
                        .get()
                        .supplyGlobal(() -> applyNext.apply(delivery))
                        .thenCompose(stage -> stage)
                        .whenComplete((success, failure) -> complete(delivery, success, failure));
        } catch (RuntimeException failure) {
            complete(delivery, false, failure);
        }
    }

    public void drain(Delivery delivery) {
        boolean accepted;
        synchronized (owner) {
            if (inbox.applying() != delivery) return;
            accepted =
                    delivery.event().type() != MatchEventType.RELEASED
                            || release.acknowledgeRelease(delivery.event());
        }
        complete(delivery, accepted, null);
    }

    private void complete(Delivery delivery, Boolean success, Throwable failure) {
        if (failure != null || !Boolean.TRUE.equals(success)) {
            inbox.reject(delivery, failure);
            return;
        }
        synchronized (owner) {
            lastActivityMillis = System.currentTimeMillis();
        }
        inbox.persist(
                delivery,
                () -> commit.apply(delivery.event(), owner),
                () -> enabled.getAsBoolean() && !owner.resourcesReleased());
    }

    public boolean heartbeatExpired(long nowMillis, long timeoutMillis) {
        return (owner.state() == MatchState.COUNTDOWN || owner.state() == MatchState.RUNNING)
                && nowMillis - lastActivityMillis > timeoutMillis;
    }

    public boolean allRemoteParticipantsOffline() {
        return remoteOnlineParticipantCount == 0;
    }

    public boolean applyHeartbeat(MatchEvent event) {
        String online = event.attributes().get("online");
        if (online == null) return true;
        try {
            int count = Integer.parseInt(online);
            if (count >= 0) remoteOnlineParticipantCount = count;
        } catch (NumberFormatException ignored) {
            // Keep accepting the heartbeat for liveness even if an older worker omits a valid
            // count.
        }
        return true;
    }
}

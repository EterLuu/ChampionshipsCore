package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class WorldReleaseBarrier {
    private final RemoteWorldMatch owner;

    public WorldReleaseBarrier(RemoteWorldMatch owner) {
        this.owner = owner;
    }

    private boolean cancelledBeforePrepare;
    private boolean abortRequested;
    private long lastReleaseRequest;
    private boolean releaseAcknowledged;
    private UUID successor;
    private long successorEpoch;
    private boolean workerReadyObserved;
    private boolean admissionRejected;

    public void expectSuccessor(MatchManifest next) {
        successor = next.matchId();
        successorEpoch = next.epoch();
    }

    public void cancelBeforePrepare() {
        cancelledBeforePrepare = true;
    }

    public boolean acknowledged() {
        return releaseAcknowledged;
    }

    public void observed(MatchEvent event) {
        if (event.type() == MatchEventType.READY) workerReadyObserved = true;
        if (event.type() == MatchEventType.PREPARE_FAILED)
            admissionRejected =
                    !workerReadyObserved
                            && !event.attributes().getOrDefault("reason", "").isBlank();
    }

    public boolean markAbortRequested() {
        if (cancelledBeforePrepare
                || abortRequested
                || releaseAcknowledged
                || owner.resourcesReleased()) return false;
        abortRequested = true;
        lastReleaseRequest = System.currentTimeMillis();
        return true;
    }

    public CompletionStage<Void> publishAbort(String reason, MatchCommandPublisher commands) {
        CompletionStage<Void> sent;
        try {
            sent = commands.publishCommand(owner.abortCommand(reason)).thenApply(receipt -> null);
        } catch (RuntimeException failure) {
            sent = CompletableFuture.failedFuture(failure);
        }
        return sent.whenComplete(
                (ignored, failure) -> {
                    synchronized (owner) {
                        abortRequested = false;
                    }
                });
    }

    public boolean releasing() {
        return lastReleaseRequest != 0 || releaseAcknowledged;
    }

    public boolean releaseDue(long now, long lastActivityMillis) {
        if (cancelledBeforePrepare
                || abortRequested
                || releaseAcknowledged
                || owner.resourcesReleased()
                || !owner.state().terminal()) return false;
        if (lastReleaseRequest != 0) return now - lastReleaseRequest >= 15_000L;
        return (owner.state() == MatchState.ABORTED || !owner.manifest().runMode().formalEvent())
                && now - lastActivityMillis >= 20_000L;
    }

    public boolean acknowledgeRelease(MatchEvent event) {
        String worlds = event.attributes().getOrDefault("worlds", "");
        boolean unclaimed = "unclaimed".equals(worlds) && admissionRejected && !workerReadyObserved;
        if (!owner.state().terminal() || !MatchMessages.validRelease(event)) return false;
        if ("unclaimed".equals(worlds) && !unclaimed) return false;
        if ("handoff".equals(worlds)
                && (!owner.manifest().runMode().formalEvent()
                        || owner.state() != MatchState.FINISHED
                        || successor == null
                        || !successor.toString().equals(event.attributes().get("nextMatchId"))
                        || !Long.toString(successorEpoch)
                                .equals(event.attributes().get("nextEpoch")))) return false;
        releaseAcknowledged = true;
        return true;
    }
}

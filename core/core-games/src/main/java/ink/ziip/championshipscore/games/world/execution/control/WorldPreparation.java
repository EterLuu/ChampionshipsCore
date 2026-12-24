package ink.ziip.championshipscore.games.world.execution.control;

import ink.ziip.championshipscore.games.world.execution.RemoteWorldMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;
import ink.ziip.championshipscore.spi.test.TestSessionManager;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.ToLongFunction;

public final class WorldPreparation {
    private WorldPreparation() {}

    /** The manifest alone grants no world access. PREPARE is the only ownership boundary. */
    public static CompletionStage<Boolean> open(
            CompletionStage<Void> saved,
            Runnable validate,
            RemoteWorldMatch match,
            MatchCommandPublisher commands,
            PlatformScheduler scheduler,
            CompletableFuture<Void> reservation,
            CompletableFuture<Boolean> admission,
            TestSessionManager leases) {
        return open(
                saved,
                validate,
                match,
                commands,
                scheduler,
                reservation,
                admission,
                leases,
                ignored -> 0L);
    }

    public static CompletionStage<Boolean> open(
            CompletionStage<Void> saved,
            Runnable validate,
            RemoteWorldMatch match,
            MatchCommandPublisher commands,
            PlatformScheduler scheduler,
            CompletableFuture<Void> reservation,
            CompletableFuture<Boolean> admission,
            TestSessionManager leases,
            ToLongFunction<UUID> formalBotGenerations) {
        var manifest = match.manifest();
        var previousRound = match.previousRound();
        var instance = match.instance();
        saved.whenComplete(
                (ignored, failure) -> {
                    if (failure == null) reservation.complete(null);
                    else reservation.completeExceptionally(failure);
                });
        reservation
                .thenCompose(
                        ignored -> {
                            if (match.state() != MatchState.CREATED)
                                throw new java.util.concurrent.CancellationException();
                            return commands.publishManifest(manifest);
                        })
                .thenCompose(
                        ignored ->
                                scheduler.supplyGlobal(
                                        () -> {
                                            if (match.state() != MatchState.CREATED)
                                                return CompletableFuture.completedFuture(false);
                                            validate.run();
                                            var attributes =
                                                    previousRound != null
                                                            ? previousRound.attributes()
                                                            : manifest.runMode().formalEvent()
                                                                    ? Map.of(
                                                                            "coreSettlement",
                                                                            "true")
                                                                    : Map.<String, String>of();
                                            if (manifest.runMode().test()
                                                    && instance.getGameConfig() != null) {
                                                attributes =
                                                        Map.of(
                                                                "testMap",
                                                                java.util.Objects.toString(
                                                                        instance.getGameConfig()
                                                                                .getAreaName(),
                                                                        manifest.slotId()),
                                                                "testRound",
                                                                Integer.toString(
                                                                        instance.getExecutionContext()
                                                                                .roundNumber()));
                                            }
                                            if (leases != null
                                                    && (manifest.runMode().test()
                                                            || manifest.runMode()
                                                                    == MatchRunMode.GAME
                                                            || manifest.runMode()
                                                                    == MatchRunMode.DAILY)) {
                                                attributes = new HashMap<>(attributes);
                                                for (var player : manifest.participants()) {
                                                    long expiry =
                                                            leases.telemetryExpiryMillis(
                                                                    player.username(),
                                                                    player.uuid());
                                                    if (expiry > 0)
                                                        attributes.put(
                                                                "telemetry." + player.uuid(),
                                                                Long.toString(expiry));
                                                }
                                            }
                                            if (!manifest.runMode().test()
                                                    && formalBotGenerations != null) {
                                                Map<String, String> botAttributes = null;
                                                for (var player : manifest.participants()) {
                                                    long generation =
                                                            formalBotGenerations.applyAsLong(
                                                                    player.uuid());
                                                    if (generation <= 0L) continue;
                                                    if (botAttributes == null)
                                                        botAttributes = new HashMap<>(attributes);
                                                    botAttributes.put(
                                                            "botState." + player.uuid(),
                                                            Long.toString(generation));
                                                }
                                                if (botAttributes != null) {
                                                    if (instance.getGameConfig() != null) {
                                                        botAttributes.putIfAbsent(
                                                                "botMap",
                                                                java.util.Objects.toString(
                                                                        instance.getGameConfig()
                                                                                .getAreaName(),
                                                                        manifest.slotId()));
                                                        botAttributes.putIfAbsent(
                                                                "botRound",
                                                                Integer.toString(
                                                                        instance.getExecutionContext()
                                                                                .roundNumber()));
                                                    }
                                                    attributes = botAttributes;
                                                }
                                            }
                                            var prepare =
                                                    MatchMessages.command(
                                                            manifest.matchId(),
                                                            manifest.epoch(),
                                                            MatchCommandType.PREPARE,
                                                            attributes,
                                                            Clock.systemUTC());
                                            if (!match.markPreparing())
                                                return CompletableFuture.completedFuture(false);
                                            return commands.publishCommand(
                                                            prepare.withSlot(manifest.slotId()))
                                                    .thenApply(receipt -> true);
                                        }))
                .thenCompose(stage -> stage)
                .handle(
                        (started, failure) -> {
                            if (admission.isDone()) return CompletableFuture.completedFuture(false);
                            return scheduler.supplyGlobal(
                                    () ->
                                            failure == null
                                                    ? admission.complete(started)
                                                    : admission.completeExceptionally(failure));
                        })
                .thenCompose(stage -> stage)
                .exceptionally(failure -> admission.completeExceptionally(failure));
        return admission.minimalCompletionStage();
    }
}

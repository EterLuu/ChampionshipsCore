package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlan;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCoursePlanner;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseReveal;

import org.bukkit.Location;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

/** A single seed, its chunk tickets and the reveal belong to a reservation or a live session. */
final class RiptideCourseBuild implements AutoCloseable {
    private final RiptideRushSlot slot;
    private final RuntimePlugin plugin;
    private final Set<ArenaChunkPreloader.ChunkTicket> courseTickets = new java.util.HashSet<>();
    RiptideCourseGeometry geometry;
    RiptideCoursePlan coursePlan;
    RiptideCourseReveal courseReveal;
    private boolean closed;

    RiptideCourseBuild(RiptideRushSlot slot) {
        this.slot = slot;
        this.plugin = slot.plugin();
    }

    void plan(RiptideRushConfig config) {
        if (coursePlan != null) return;
        coursePlan = RiptideCoursePlanner.plan(config, config.nextCourseSeed());
        geometry = config.resolveGeometry(coursePlan);
    }

    CompletableFuture<Boolean> generate(RiptideRushConfig config, BooleanSupplier phase) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (courseReveal != null) return CompletableFuture.completedFuture(true);
        long gameGeneration = slot.captureGameGeneration();
        BooleanSupplier current =
                () ->
                        !closed
                                && slot.captureGameGeneration() == gameGeneration
                                && plugin.isLoaded()
                                && phase.getAsBoolean();
        try {
            plan(config);
            slot.log(
                    Level.INFO,
                    MessageConfig.logText("logs.games.RiptideRush.area.start-formal-preparation-3"),
                    "seed="
                            + coursePlan.seed()
                            + " generator="
                            + coursePlan.algorithmVersion()
                            + " ticks="
                            + coursePlan.estimatedTicks()
                            + " length="
                            + coursePlan.totalSteps()
                            + " mathMin="
                            + config.getMinimumOperand()
                            + " mathMax="
                            + config.getMaximumOperand()
                            + " plan="
                            + new com.google.gson.Gson().toJson(coursePlan.logLevels()));
            List<Location> chunks = new ArrayList<>();
            var reserved = config.resolveGenerationGeometry();
            for (int step = -geometry.halfLength(); step <= reserved.totalSteps(); step += 16)
                chunks.add(geometry.centerAt(step));
            chunks.add(geometry.centerAt(reserved.totalSteps() + geometry.halfLength()));
            var finishPlatform = config.resolveFinishPlatform();
            if (finishPlatform != null) chunks.addAll(finishPlatform.preloadLocations(geometry));
            ArenaChunkPreloader.preload(plugin, chunks, 1, courseTickets, current)
                    .whenComplete(
                            (unused, preloadFailure) -> {
                                if (!current.getAsBoolean()) {
                                    result.complete(false);
                                    return;
                                }
                                if (preloadFailure != null) {
                                    result.completeExceptionally(preloadFailure);
                                    return;
                                }
                                RiptideCourseGenerator.generateAsync(
                                                plugin, config, coursePlan, current)
                                        .whenComplete(
                                                (built, failure) -> {
                                                    if (!current.getAsBoolean()) {
                                                        result.complete(false);
                                                        return;
                                                    }
                                                    if (failure != null) {
                                                        result.completeExceptionally(failure);
                                                        return;
                                                    }
                                                    if (!Boolean.TRUE.equals(built)) {
                                                        result.complete(false);
                                                        return;
                                                    }
                                                    try {
                                                        courseReveal =
                                                                new RiptideCourseReveal(
                                                                        config,
                                                                        geometry,
                                                                        coursePlan.levels());
                                                        result.complete(true);
                                                    } catch (RuntimeException error) {
                                                        result.completeExceptionally(error);
                                                    }
                                                });
                            });
        } catch (RuntimeException exception) {
            result.completeExceptionally(exception);
        }
        return result;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (geometry != null) RiptideCourseGenerator.cancel(geometry.centerAt(0).getWorld());
            if (courseReveal != null) courseReveal.close();
        } finally {
            ArenaChunkPreloader.release(plugin, courseTickets);
        }
    }
}

package ink.ziip.championshipscore.core.daily.entry;

import ink.ziip.championshipscore.core.daily.stats.LaserShowdownStats;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;

/** Persisted per-player per-map aggregate for one DAILY game. */
public record DailyMapStatEntry(
        @NotNull UUID uuid,
        @NotNull String username,
        @NotNull GameTypeEnum game,
        @NotNull String map,
        long gamesPlayed,
        long wins,
        long maxTasks,
        long maxLines,
        long maxFirstTasks,
        double maxDragonDamage,
        long firstLiberate,
        long firstNextGen,
        long firstGateway,
        long maxStars,
        long finishes,
        long updatedAt,
        LaserShowdownStats laser,
        Map<String, Long> metrics) {

    public DailyMapStatEntry {
        metrics = Map.copyOf(metrics);
    }

    public DailyMapStatEntry(
            UUID uuid,
            String username,
            GameTypeEnum game,
            String map,
            long gamesPlayed,
            long wins,
            long maxTasks,
            long maxLines,
            long maxFirstTasks,
            double maxDragonDamage,
            long firstLiberate,
            long firstNextGen,
            long firstGateway,
            long maxStars,
            long finishes,
            long updatedAt,
            LaserShowdownStats laser) {
        this(
                uuid,
                username,
                game,
                map,
                gamesPlayed,
                wins,
                maxTasks,
                maxLines,
                maxFirstTasks,
                maxDragonDamage,
                firstLiberate,
                firstNextGen,
                firstGateway,
                maxStars,
                finishes,
                updatedAt,
                laser,
                Map.of());
    }

    public DailyMapStatEntry(
            UUID uuid,
            String username,
            GameTypeEnum game,
            String map,
            long gamesPlayed,
            long wins,
            long maxTasks,
            long maxLines,
            long maxFirstTasks,
            double maxDragonDamage,
            long firstLiberate,
            long firstNextGen,
            long firstGateway,
            long maxStars,
            long finishes,
            long updatedAt) {
        this(
                uuid,
                username,
                game,
                map,
                gamesPlayed,
                wins,
                maxTasks,
                maxLines,
                maxFirstTasks,
                maxDragonDamage,
                firstLiberate,
                firstNextGen,
                firstGateway,
                maxStars,
                finishes,
                updatedAt,
                LaserShowdownStats.EMPTY);
    }
}

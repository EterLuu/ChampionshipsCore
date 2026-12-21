package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot;
import ink.ziip.championshipscore.core.daily.stats.LaserShowdownStats;
import ink.ziip.championshipscore.games.laser.model.LaserGun;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/** Per-round team standings, personal counters and DAILY results share one source of scores. */
final class LaserShowdownScores {
    private static final class PlayerStats {
        volatile int kills;
        long hits, heads;
        final EnumMap<LaserGun, Long> lives = new EnumMap<>(LaserGun.class);

        LaserShowdownStats snapshot() {
            return new LaserShowdownStats(
                    1,
                    kills,
                    hits,
                    heads,
                    lives.getOrDefault(LaserGun.SNIPER, 0L),
                    lives.getOrDefault(LaserGun.RIFLE, 0L),
                    lives.getOrDefault(LaserGun.SMG, 0L),
                    lives.getOrDefault(LaserGun.MACHINE, 0L),
                    lives.getOrDefault(LaserGun.SHOTGUN, 0L));
        }
    }

    private final Map<UUID, PlayerStats> players = new ConcurrentHashMap<>();
    private final Map<ChampionshipTeam, Integer> teams = new ConcurrentHashMap<>();

    private PlayerStats stats(UUID id) {
        return players.computeIfAbsent(id, ignored -> new PlayerStats());
    }

    void life(UUID id, LaserGun choice) {
        stats(id).lives.merge(choice, 1L, Long::sum);
    }

    void hit(UUID id, boolean head) {
        var player = stats(id);
        player.hits++;
        if (head) player.heads++;
    }

    int elimination(UUID id, ChampionshipTeam team) {
        if (team != null) teams.merge(team, 1, Integer::sum);
        return ++stats(id).kills;
    }

    int individual(UUID id) {
        var player = players.get(id);
        return player == null ? 0 : player.kills;
    }

    LaserShowdownStats snapshot(UUID id) {
        var player = players.get(id);
        return (player == null ? new PlayerStats() : player).snapshot();
    }

    /**
     * A departing player cannot earn a personal result. Points earned for the team stay in the
     * match.
     */
    void remove(UUID id) {
        players.remove(id);
    }

    int score(ChampionshipTeam team) {
        return teams.getOrDefault(team, 0);
    }

    List<ChampionshipTeam> ranked(Collection<ChampionshipTeam> roster) {
        return roster.stream()
                .sorted(
                        Comparator.comparingInt(this::score)
                                .reversed()
                                .thenComparingInt(ChampionshipTeam::getId))
                .toList();
    }

    void awardRanks(
            Collection<ChampionshipTeam> roster,
            BiConsumer<UUID, Double> award,
            GamesConfigSnapshot.LaserShowdownScoring scoring) {
        int previous = -1;
        double reward = (double) scoring.teamRankFirst() + scoring.teamRankDecrement();
        for (var team : ranked(roster)) {
            int current = score(team);
            if (current != previous) {
                reward = Math.max(scoring.teamRankMinimum(), reward - scoring.teamRankDecrement());
                previous = current;
            }
            for (var player : team.getMembers()) award.accept(player, reward);
        }
    }
}

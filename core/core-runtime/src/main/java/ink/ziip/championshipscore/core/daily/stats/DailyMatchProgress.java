package ink.ziip.championshipscore.core.daily.stats;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.daily.DailySession;
import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.*;
import java.util.function.Function;

/**
 * Server-thread progress held by exactly one DAILY session, including its milestone deduplication.
 */
public final class DailyMatchProgress {
    private record Milestone(int team, DailyRecordType type) {}

    private final Map<UUID, PlayerProgress> players = new HashMap<>();
    private final Set<Milestone> milestones = new HashSet<>();
    private ChampionshipTeam bingoWinner;

    void bingoWinner(ChampionshipTeam winner) {
        bingoWinner = winner;
    }

    boolean first(ChampionshipTeam team, DailyRecordType type) {
        return milestones.add(new Milestone(team.getId(), type));
    }

    public void remove(Set<UUID> ids) {
        players.keySet().removeAll(ids);
    }

    PlayerProgress player(UUID id) {
        return players.computeIfAbsent(id, ignored -> new PlayerProgress());
    }

    static final class PlayerProgress {
        private long lines, tasks, firsts, stars;
        private double damage;
        private boolean liberated, nextGeneration, gateway, finished;
        private long duration = -1;

        void bingo(long lines, long tasks, long firsts) {
            this.lines = Math.max(this.lines, lines);
            this.tasks = Math.max(this.tasks, tasks);
            this.firsts = Math.max(this.firsts, firsts);
        }

        void dragonDamage(double total) {
            if (Double.isFinite(total)) damage = Math.max(damage, total);
        }

        void advancement(String key) {
            switch (key) {
                case "end/kill_dragon" -> liberated = true;
                case "end/dragon_egg" -> nextGeneration = true;
                case "end/enter_end_gateway" -> gateway = true;
            }
        }

        void parkour(long stars, boolean finished, long elapsed) {
            this.stars = Math.max(stars, this.stars);
            this.finished |= finished;
            if (finished && elapsed >= 0 && (duration < 0 || elapsed < duration))
                duration = elapsed;
        }

        DailyMatchAward award(
                DailySession session,
                UUID id,
                String name,
                String team,
                double score,
                boolean won,
                DailyCombatStats combat,
                long now) {
            var result =
                    new DailyMatchResultEntry(
                            session.matchId(),
                            id,
                            name,
                            session.game(),
                            session.map(),
                            team,
                            score,
                            won,
                            lines,
                            tasks,
                            now);
            var map =
                    new DailyMapStatEntry(
                            id,
                            name,
                            session.game(),
                            session.map(),
                            1L,
                            won ? 1L : 0L,
                            tasks,
                            lines,
                            firsts,
                            damage,
                            liberated ? 1L : 0L,
                            nextGeneration ? 1L : 0L,
                            gateway ? 1L : 0L,
                            stars,
                            finished ? 1L : 0L,
                            now,
                            combat == null
                                    ? LaserShowdownStats.EMPTY
                                    : combat.getPlayerCombatStats(id),
                            combat == null ? Map.of() : combat.getPlayerMetrics(id));
            var records = new ArrayList<DailyPkwRecordEntry>();
            if (session.game() == GameTypeEnum.ParkourWarrior && finished && duration >= 0) {
                records.add(
                        new DailyPkwRecordEntry(
                                id,
                                name,
                                session.map(),
                                DailyPkwRecordType.STARS_TIME,
                                stars,
                                duration,
                                session.matchId(),
                                now));
                records.add(
                        new DailyPkwRecordEntry(
                                id,
                                name,
                                session.map(),
                                DailyPkwRecordType.POINTS_TIME,
                                score,
                                duration,
                                session.matchId(),
                                now));
            }
            var times =
                    combat == null ? Map.<DailyRecordType, Long>of() : combat.getPlayerTimes(id);
            return new DailyMatchAward(
                    result,
                    map,
                    records,
                    times.entrySet().stream()
                            .map(
                                    time ->
                                            DailyStatsManager.timedRecord(
                                                    session,
                                                    id,
                                                    name,
                                                    time.getKey(),
                                                    time.getValue(),
                                                    null,
                                                    now))
                            .toList());
        }
    }

    List<DailyMatchAward> capture(
            DailySession session, Map<UUID, Double> points, Function<UUID, String> names) {
        var roster = session.players();
        var combatStats =
                session.instance().activeSession() instanceof DailyCombatStats area
                        ? area
                        : session.instance() instanceof DailyCombatStats remote ? remote : null;
        // An operator stop without a gameplay outcome must not turn a zero score into two wins.
        if (session.game() == GameTypeEnum.MineHunt
                && (combatStats == null || !combatStats.hasOutcome())) return List.of();
        var scores = new LinkedHashMap<ChampionshipTeam, Double>();
        for (var team : session.teams()) {
            if (Collections.disjoint(team.getMembers(), roster)) continue;
            double score =
                    combatStats != null
                            ? combatStats.getTeamScore(team)
                            : team.getMembers().stream()
                                    .filter(roster::contains)
                                    .mapToDouble(id -> points.getOrDefault(id, 0D))
                                    .sum();
            scores.put(team, score);
        }
        double best = scores.values().stream().mapToDouble(Double::doubleValue).max().orElse(0D);
        long now = System.currentTimeMillis();
        var awards = new ArrayList<DailyMatchAward>();
        scores.forEach(
                (team, score) -> {
                    // The winning faction may have detached before a remote result arrives.
                    boolean won =
                            switch (session.game()) {
                                case Bingo -> team == bingoWinner;
                                case MineHunt -> score > 0D;
                                default -> score == best;
                            };
                    for (UUID id : team.getMembers()) {
                        if (!roster.contains(id)) continue;
                        awards.add(
                                player(id)
                                        .award(
                                                session,
                                                id,
                                                names.apply(id),
                                                team.getName(),
                                                points.getOrDefault(id, 0D),
                                                won,
                                                combatStats,
                                                now));
                    }
                });
        return List.copyOf(awards);
    }
}

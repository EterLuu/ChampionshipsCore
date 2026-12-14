package ink.ziip.championshipscore.api.rank;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.rank.entry.PlayerPointEntry;

import org.jetbrains.annotations.NotNull;

import java.util.*;

final class ChampionshipArchiveBuilder {
    private ChampionshipArchiveBuilder() {}

    /** A current formal team as seen by the archive builder. */
    record ArchiveTeam(
            int id,
            @NotNull String name,
            @NotNull Map<UUID, String> memberNames,
            @NotNull Set<UUID> substitutes) {}

    /** Converts one raw entry into its exported contribution, using the stored round order. */
    @FunctionalInterface
    interface ArchiveWeighting {
        double contribution(@NotNull PlayerPointEntry entry, int storedOrder);
    }

    private static final class ArchivePlayer {
        private final EnumMap<GameTypeEnum, Double> scores = new EnumMap<>(GameTypeEnum.class);
        private ArchiveTeam team;
        private int teamOrder = Integer.MIN_VALUE;
        private int teamEntryId = Integer.MIN_VALUE;
        private String name;
        private int nameOrder = Integer.MIN_VALUE;
        private int nameEntryId = Integer.MIN_VALUE;
    }

    /**
     * Builds the results archive from the games actually started and the players who actually have
     * score rows, so substitutes and players swapped out mid-event keep exactly their own games.
     * Exported sort orders are renumbered contiguously; weighting keeps the stored round order used
     * by the live leaderboard.
     */
    static ChampionshipArchiveSnapshot build(
            @NotNull Map<GameTypeEnum, Integer> gameOrder,
            @NotNull List<ArchiveTeam> teams,
            @NotNull List<PlayerPointEntry> entries,
            @NotNull ArchiveWeighting weighting,
            @NotNull java.util.function.Consumer<String> warnings) {
        List<Map.Entry<GameTypeEnum, Integer>> started =
                gameOrder.entrySet().stream()
                        .filter(
                                entry ->
                                        RankStandings.isScoringGame(entry.getKey())
                                                && entry.getValue() >= 1)
                        .sorted(
                                Map.Entry.<GameTypeEnum, Integer>comparingByValue()
                                        .thenComparing(Map.Entry.comparingByKey()))
                        .toList();
        EnumMap<GameTypeEnum, Integer> sortOrders = new EnumMap<>(GameTypeEnum.class);
        List<ChampionshipArchiveSnapshot.ArchiveGame> games = new ArrayList<>();
        for (Map.Entry<GameTypeEnum, Integer> game : started) {
            sortOrders.put(game.getKey(), sortOrders.size() + 1);
            games.add(
                    new ChampionshipArchiveSnapshot.ArchiveGame(
                            game.getKey().name(), sortOrders.size()));
        }

        Map<Integer, ArchiveTeam> teamById = new HashMap<>();
        Map<String, ArchiveTeam> teamByName = new HashMap<>();
        Map<Integer, EnumMap<GameTypeEnum, Double>> teamScores = new HashMap<>();
        for (ArchiveTeam team : teams) {
            teamById.put(team.id(), team);
            teamByName.putIfAbsent(team.name().toLowerCase(Locale.ROOT), team);
            teamScores.put(team.id(), new EnumMap<>(GameTypeEnum.class));
        }

        Map<UUID, ArchivePlayer> players = new LinkedHashMap<>();
        Set<String> unresolvedTeams = new LinkedHashSet<>();
        Set<UUID> unresolvedPlayers = new LinkedHashSet<>();
        for (PlayerPointEntry entry : entries) {
            Integer sortOrder = sortOrders.get(entry.getGame());
            if (entry.getValid() != 1 || entry.getUuid() == null || sortOrder == null) continue;
            ArchiveTeam team = teamById.get(entry.getTeamId());
            if (team == null && entry.getTeam() != null)
                team = teamByName.get(entry.getTeam().toLowerCase(Locale.ROOT));
            if (team == null) {
                if (unresolvedTeams.add(entry.getTeamId() + ":" + entry.getTeam()))
                    warnings.accept(
                            "Skipping score rows of unknown team id="
                                    + entry.getTeamId()
                                    + " name="
                                    + entry.getTeam());
                unresolvedPlayers.add(entry.getUuid());
                continue;
            }
            int storedOrder = gameOrder.get(entry.getGame());
            double contribution = weighting.contribution(entry, storedOrder);
            teamScores.get(team.id()).merge(entry.getGame(), contribution, Double::sum);
            ArchivePlayer player =
                    players.computeIfAbsent(entry.getUuid(), ignored -> new ArchivePlayer());
            player.scores.merge(entry.getGame(), contribution, Double::sum);
            if (sortOrder > player.teamOrder
                    || sortOrder == player.teamOrder && entry.getId() > player.teamEntryId) {
                player.team = team;
                player.teamOrder = sortOrder;
                player.teamEntryId = entry.getId();
            }
            if (entry.getUsername() != null
                    && !entry.getUsername().isBlank()
                    && (sortOrder > player.nameOrder
                            || sortOrder == player.nameOrder
                                    && entry.getId() > player.nameEntryId)) {
                player.name = entry.getUsername();
                player.nameOrder = sortOrder;
                player.nameEntryId = entry.getId();
            }
        }
        for (UUID uuid : unresolvedPlayers)
            if (!players.containsKey(uuid))
                warnings.accept("Skipping player " + uuid + ": team cannot be resolved");

        List<ChampionshipArchiveSnapshot.TeamScore> rankedTeams =
                teams.stream()
                        .map(
                                team -> {
                                    Map<GameTypeEnum, Double> scores = teamScores.get(team.id());
                                    return new ChampionshipArchiveSnapshot.TeamScore(
                                            team.name(),
                                            0,
                                            RankStandings.rounded(
                                                    scores.values().stream()
                                                            .mapToDouble(Double::doubleValue)
                                                            .sum()),
                                            archiveGameScores(started, sortOrders, scores, true));
                                })
                        .sorted(
                                Comparator.comparingDouble(
                                                ChampionshipArchiveSnapshot.TeamScore::totalScore)
                                        .reversed()
                                        .thenComparing(
                                                ChampionshipArchiveSnapshot.TeamScore::name,
                                                String.CASE_INSENSITIVE_ORDER))
                        .toList();
        List<ChampionshipArchiveSnapshot.TeamScore> withRanks = new ArrayList<>(rankedTeams.size());
        for (int index = 0; index < rankedTeams.size(); index++) {
            ChampionshipArchiveSnapshot.TeamScore team = rankedTeams.get(index);
            withRanks.add(
                    new ChampionshipArchiveSnapshot.TeamScore(
                            team.name(), index + 1, team.totalScore(), team.gameScores()));
        }

        List<ChampionshipArchiveSnapshot.PlayerScore> playerScores = new ArrayList<>();
        players.forEach(
                (uuid, player) -> {
                    String name = player.name;
                    if (name == null) name = player.team.memberNames().get(uuid);
                    for (int index = 0; name == null && index < teams.size(); index++)
                        name = teams.get(index).memberNames().get(uuid);
                    if (name == null) {
                        warnings.accept("Player " + uuid + " has no known username");
                        name = uuid.toString();
                    }
                    playerScores.add(
                            new ChampionshipArchiveSnapshot.PlayerScore(
                                    name,
                                    uuid.toString(),
                                    player.team.name(),
                                    RankStandings.rounded(
                                            player.scores.values().stream()
                                                    .mapToDouble(Double::doubleValue)
                                                    .sum()),
                                    player.team.memberNames().containsKey(uuid)
                                            && player.team.substitutes().contains(uuid),
                                    archiveGameScores(started, sortOrders, player.scores, false)));
                });
        playerScores.sort(
                Comparator.comparing(
                                ChampionshipArchiveSnapshot.PlayerScore::teamName,
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(
                                ChampionshipArchiveSnapshot.PlayerScore::name,
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(ChampionshipArchiveSnapshot.PlayerScore::uuid));
        return new ChampionshipArchiveSnapshot(
                List.copyOf(games), List.copyOf(withRanks), List.copyOf(playerScores));
    }

    /** Teams list every started game; players list only the games they have score rows for. */
    private static List<ChampionshipArchiveSnapshot.GameScore> archiveGameScores(
            List<Map.Entry<GameTypeEnum, Integer>> started,
            Map<GameTypeEnum, Integer> sortOrders,
            Map<GameTypeEnum, Double> scores,
            boolean everyGame) {
        return started.stream()
                .map(Map.Entry::getKey)
                .filter(game -> everyGame || scores.containsKey(game))
                .map(
                        game ->
                                new ChampionshipArchiveSnapshot.GameScore(
                                        game.name(),
                                        game.toString(),
                                        game.name(),
                                        sortOrders.get(game),
                                        RankStandings.rounded(scores.getOrDefault(game, 0D))))
                .toList();
    }
}

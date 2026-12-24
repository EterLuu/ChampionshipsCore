package ink.ziip.championshipscore.core.event;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.rank.ChampionshipArchiveSnapshot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class ChampionshipResultsExporter {
    /** Omits absent optional fields such as {@code variantKey}. */
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** Writes the assembled tree, keeping the explicit {@code championTeamName: null}. */
    private static final Gson WRITER =
            new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().serializeNulls().create();

    private ChampionshipResultsExporter() {}

    /**
     * Writes {@code state/exports/<slug>-results.json}. Games played outside the imported pool are
     * kept without a {@code variantKey}; cc-web validates them and the admin may fix the pool and
     * re-upload the same file. Finale games never carry scores.
     */
    public static @NotNull Path export(
            @NotNull Path dataDirectory,
            @NotNull EventStateStore.ActiveEvent event,
            @NotNull ChampionshipArchiveSnapshot snapshot,
            @Nullable String championTeamName)
            throws IOException {
        return export(dataDirectory, event, snapshot, championTeamName, null);
    }

    public static @NotNull Path export(
            Path dataDirectory,
            EventStateStore.ActiveEvent event,
            ChampionshipArchiveSnapshot snapshot,
            @Nullable String championTeamName,
            @Nullable FinaleResolution override)
            throws IOException {
        String eventSlug = event.slug();
        if (!eventSlug.matches("[a-z0-9][a-z0-9-]{1,31}"))
            throw new IllegalArgumentException("Invalid championship slug");
        Map<GameTypeEnum, EventStateStore.EventGame> pool = new EnumMap<>(GameTypeEnum.class);
        for (EventStateStore.EventGame game : event.games()) pool.putIfAbsent(game.type(), game);
        String champion =
                championTeamName == null
                        ? null
                        : snapshot.teams().stream()
                                .map(ChampionshipArchiveSnapshot.TeamScore::name)
                                .filter(name -> name.equalsIgnoreCase(championTeamName))
                                .findFirst()
                                .orElseThrow(
                                        () ->
                                                new IllegalArgumentException(
                                                        "Champion team is not in the score table"));
        List<GameEntry> games =
                snapshot.games().stream()
                        .map(
                                game ->
                                        new GameEntry(
                                                scoringGame(game.gameKey()).name(),
                                                game.sortOrder()))
                        .toList();
        List<TeamResult> teams =
                snapshot.teams().stream()
                        .map(
                                team ->
                                        new TeamResult(
                                                team.name(),
                                                team.rank(),
                                                team.totalScore(),
                                                team.gameScores().stream()
                                                        .map(score -> teamScore(score, pool))
                                                        .toList()))
                        .toList();
        List<PlayerResult> players =
                snapshot.players().stream()
                        .map(
                                player ->
                                        new PlayerResult(
                                                player.name(),
                                                player.uuid(),
                                                player.teamName(),
                                                player.totalScore(),
                                                player.isSubstitute(),
                                                player.gameScores().stream()
                                                        .map(
                                                                score ->
                                                                        new PlayerGameResult(
                                                                                scoringGame(
                                                                                                score
                                                                                                        .gameKey())
                                                                                        .name(),
                                                                                score.sortOrder(),
                                                                                score.score()))
                                                        .toList()))
                        .toList();
        JsonObject results = new JsonObject();
        results.addProperty("eventId", event.id());
        results.addProperty("eventSlug", event.slug());
        results.add(
                "championTeamName",
                champion == null ? JsonNull.INSTANCE : new JsonPrimitive(champion));
        if (champion != null) {
            var recorded = event.finale();
            if (override != null) results.addProperty("finaleResolution", override.name());
            else if (recorded != null && champion.equalsIgnoreCase(recorded.championTeam()))
                results.addProperty("finaleResolution", recorded.resolution().name());
        }
        results.add("games", GSON.toJsonTree(games));
        results.add("teams", GSON.toJsonTree(teams));
        results.add("players", GSON.toJsonTree(players));
        Path exports = PluginPaths.of(dataDirectory).exportsDir();
        Files.createDirectories(exports);
        Path target = exports.resolve(eventSlug + "-results.json");
        Path temporary = Files.createTempFile(exports, eventSlug + "-results-", ".tmp");
        try {
            Files.writeString(
                    temporary,
                    WRITER.toJson(results) + System.lineSeparator(),
                    StandardCharsets.UTF_8);
            try {
                Files.move(
                        temporary,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return target.toAbsolutePath().normalize();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static GameTypeEnum scoringGame(String gameKey) {
        GameTypeEnum type = GameTypeEnum.valueOf(gameKey);
        if (FinaleGameRegistry.isRegistered(type))
            throw new IllegalArgumentException("Finale game cannot carry scores: " + gameKey);
        return type;
    }

    private static TeamGameResult teamScore(
            ChampionshipArchiveSnapshot.GameScore score,
            Map<GameTypeEnum, EventStateStore.EventGame> pool) {
        GameTypeEnum type = scoringGame(score.gameKey());
        EventStateStore.EventGame configured = pool.get(type);
        String variantKey =
                configured == null || configured.variantKey().isBlank()
                        ? null
                        : configured.variantKey();
        return new TeamGameResult(type.name(), variantKey, score.sortOrder(), score.score());
    }

    private record GameEntry(String gameKey, int sortOrder) {}

    private record TeamGameResult(
            String gameKey, @Nullable String variantKey, int sortOrder, double score) {}

    private record PlayerGameResult(String gameKey, int sortOrder, double score) {}

    private record TeamResult(
            String name, int rank, double totalScore, List<TeamGameResult> gameScores) {}

    private record PlayerResult(
            String name,
            String uuid,
            String teamName,
            double totalScore,
            boolean isSubstitute,
            List<PlayerGameResult> gameScores) {}
}

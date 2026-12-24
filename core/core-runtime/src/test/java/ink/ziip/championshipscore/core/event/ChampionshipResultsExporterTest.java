package ink.ziip.championshipscore.core.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.rank.ChampionshipArchiveSnapshot;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

class ChampionshipResultsExporterTest {
    @TempDir Path temporaryDirectory;

    @Test
    void writesWebCompatibleResultsJsonToTheExportsDirectory() throws Exception {
        ChampionshipArchiveSnapshot.GameScore bingo =
                new ChampionshipArchiveSnapshot.GameScore("Bingo", "宾果", "Bingo", 1, 123.5D);
        ChampionshipArchiveSnapshot.GameScore battleBox =
                new ChampionshipArchiveSnapshot.GameScore("BattleBox", "斗战方框", "BattleBox", 2, 0D);
        ChampionshipArchiveSnapshot snapshot =
                new ChampionshipArchiveSnapshot(
                        List.of(
                                new ChampionshipArchiveSnapshot.ArchiveGame("Bingo", 1),
                                new ChampionshipArchiveSnapshot.ArchiveGame("BattleBox", 2)),
                        List.of(
                                new ChampionshipArchiveSnapshot.TeamScore(
                                        "红队", 1, 123.5D, List.of(bingo, battleBox))),
                        List.of(
                                new ChampionshipArchiveSnapshot.PlayerScore(
                                        "PlayerOne",
                                        "00000000-0000-4000-8000-000000000001",
                                        "红队",
                                        0D,
                                        false,
                                        List.of(battleBox))));

        Path exported =
                ChampionshipResultsExporter.export(
                        temporaryDirectory, event("s4cc"), snapshot, "红队");

        assertEquals(
                temporaryDirectory.resolve("state/exports/s4cc-results.json").toAbsolutePath(),
                exported);
        JsonObject json = JsonParser.parseString(Files.readString(exported)).getAsJsonObject();
        assertEquals("红队", json.get("championTeamName").getAsString());
        assertEquals("s4cc", json.get("eventSlug").getAsString());
        JsonArray games = json.getAsJsonArray("games");
        assertEquals(2, games.size());
        assertEquals("BattleBox", games.get(1).getAsJsonObject().get("gameKey").getAsString());
        assertEquals(2, games.get(1).getAsJsonObject().get("sortOrder").getAsInt());

        JsonObject team = json.getAsJsonArray("teams").get(0).getAsJsonObject();
        assertEquals("红队", team.get("name").getAsString());
        JsonArray teamScores = team.getAsJsonArray("gameScores");
        assertEquals("s3cc", teamScores.get(0).getAsJsonObject().get("variantKey").getAsString());
        // Played outside the imported pool: exported without a variant instead of failing.
        assertFalse(teamScores.get(1).getAsJsonObject().has("variantKey"));
        assertEquals("BattleBox", teamScores.get(1).getAsJsonObject().get("gameKey").getAsString());

        JsonObject player = json.getAsJsonArray("players").get(0).getAsJsonObject();
        assertEquals("PlayerOne", player.get("name").getAsString());
        assertEquals("00000000-0000-4000-8000-000000000001", player.get("uuid").getAsString());
        assertEquals("红队", player.get("teamName").getAsString());
        assertFalse(player.get("isSubstitute").getAsBoolean());
        JsonArray playerScores = player.getAsJsonArray("gameScores");
        assertEquals(1, playerScores.size());
        JsonObject playerScore = playerScores.get(0).getAsJsonObject();
        assertEquals(Set.of("gameKey", "sortOrder", "score"), playerScore.keySet());
        assertEquals(0D, playerScore.get("score").getAsDouble());
    }

    @Test
    void writesAnExplicitNullChampionWhenNoneIsGiven() throws Exception {
        Path exported =
                ChampionshipResultsExporter.export(
                        temporaryDirectory,
                        event("s4cc"),
                        new ChampionshipArchiveSnapshot(List.of(), List.of(), List.of()),
                        null);
        JsonObject json = JsonParser.parseString(Files.readString(exported)).getAsJsonObject();
        assertTrue(json.has("championTeamName"));
        assertTrue(json.get("championTeamName").isJsonNull());
    }

    @Test
    void refusesScoredFinaleGames() {
        ChampionshipArchiveSnapshot snapshot =
                new ChampionshipArchiveSnapshot(
                        List.of(new ChampionshipArchiveSnapshot.ArchiveGame("Dodgebolt", 1)),
                        List.of(),
                        List.of());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        ChampionshipResultsExporter.export(
                                temporaryDirectory, event("s4cc"), snapshot, null));
    }

    @Test
    void rejectsUnsafeEventSlugs() {
        ChampionshipArchiveSnapshot snapshot =
                new ChampionshipArchiveSnapshot(List.of(), List.of(), List.of());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        ChampionshipResultsExporter.export(
                                temporaryDirectory, event("../scores"), snapshot, null));
    }

    @Test
    void refusesAnUnknownChampionInsteadOfUsingThePointsLeader() {
        ChampionshipArchiveSnapshot snapshot =
                new ChampionshipArchiveSnapshot(List.of(), List.of(), List.of());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        ChampionshipResultsExporter.export(
                                temporaryDirectory, event("s4cc"), snapshot, "Unknown"));
    }

    private static EventStateStore.ActiveEvent event(String slug) {
        return new EventStateStore.ActiveEvent(
                "00000000-0000-4000-8000-000000000002",
                slug,
                "Test",
                false,
                List.of(new EventStateStore.EventGame(GameTypeEnum.Bingo, "s3cc", "Bingo")),
                List.of(1D));
    }

    @Test
    void resolutionRequiresAMatchingChampionUnlessOverridden() throws Exception {
        var snapshot =
                new ChampionshipArchiveSnapshot(
                        List.of(),
                        List.of(new ChampionshipArchiveSnapshot.TeamScore("Red", 1, 1, List.of())),
                        List.of());
        for (var resolution : FinaleResolution.values()) {
            var active =
                    event("s4cc")
                            .withFinale(
                                    new FinaleOutcome(
                                            GameTypeEnum.Dodgebolt, "Red", resolution, 1));
            var exported =
                    ChampionshipResultsExporter.export(temporaryDirectory, active, snapshot, "red");
            assertEquals(
                    resolution.name(),
                    JsonParser.parseString(Files.readString(exported))
                            .getAsJsonObject()
                            .get("finaleResolution")
                            .getAsString());
        }
        var mismatch =
                event("s4cc")
                        .withFinale(
                                new FinaleOutcome(
                                        GameTypeEnum.Dodgebolt,
                                        "Blue",
                                        FinaleResolution.FORCE_WIN,
                                        1));
        for (var active : List.of(mismatch, event("s4cc"))) {
            var exported =
                    ChampionshipResultsExporter.export(temporaryDirectory, active, snapshot, "Red");
            assertFalse(
                    JsonParser.parseString(Files.readString(exported))
                            .getAsJsonObject()
                            .has("finaleResolution"));
        }
        var exported =
                ChampionshipResultsExporter.export(
                        temporaryDirectory, mismatch, snapshot, "Red", FinaleResolution.PLAYED);
        assertEquals(
                "PLAYED",
                JsonParser.parseString(Files.readString(exported))
                        .getAsJsonObject()
                        .get("finaleResolution")
                        .getAsString());
    }
}

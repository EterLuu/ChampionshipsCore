package ink.ziip.championshipscore.api.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WebEventApiClientTest {
    private static final String TOKEN = "a".repeat(43);

    private final WebEventApiClient client =
            new WebEventApiClient("https://cc.example.test", false, 1, 1);

    @ParameterizedTest
    @ValueSource(
            strings = {
                // Another origin.
                "https://evil.example/api/internal/championships/team-import/",
                // The configured origin with an unexpected path.
                "https://cc.example.test/not-an-import/"
            })
    void refusesForeignOriginsAndUnexpectedPathsBeforeConnecting(String prefix) {
        assertThrows(IllegalArgumentException.class, () -> client.fetchTeamImport(prefix + TOKEN));
    }

    @Test
    void resultUploadKeepsTheGamesListAndDropsScoreVariants() {
        String games = "[{\"gameKey\":\"BattleBox\",\"sortOrder\":1}]";
        JsonObject body =
                JsonParser.parseString(
                                WebEventApiClient.normalizeResultWireBody(
                                        "{\"games\":"
                                                + games
                                                + ",\"teams\":[{\"gameScores\":[{\"gameKey\":"
                                                + "\"battlebox\",\"variantKey\":\"s4cc\","
                                                + "\"sortOrder\":1,\"score\":1}]}],"
                                                + "\"players\":[]}"))
                        .getAsJsonObject();
        assertEquals(JsonParser.parseString(games), body.get("games"));
        JsonObject score =
                body.getAsJsonArray("teams")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonArray("gameScores")
                        .get(0)
                        .getAsJsonObject();
        assertEquals("BattleBox", score.get("gameKey").getAsString());
        assertFalse(score.has("variantKey"));
    }
}

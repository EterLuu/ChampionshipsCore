package ink.ziip.championshipscore.core.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@Isolated("Temporarily routes the configured cc-web host to a loopback HTTP proxy")
class WebEventApiClientTest {
    private static final String TOKEN = "a".repeat(43);

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://evil.example/api/internal/championships/team-import/",
                "https://user@cc.example.test/api/internal/championships/team-import/",
                "https://cc.example.test/api/internal/championships/team-import/%61",
                "https://cc.example.test/api/internal/championships/team-import/?token=",
                "https://cc.example.test/api/internal/championships/team-import/#",
                "https://cc.example.test/not-an-import/",
                "file:///api/internal/championships/team-import/",
                "/api/internal/championships/team-import/",
                "invalid token "
            })
    void refusesUnexpectedUrlsBeforeConnecting(String prefix) {
        try (var client = new WebEventApiClient("https://cc.example.test", false, 1, 1)) {
            assertThrows(
                    IllegalArgumentException.class, () -> client.fetchTeamImport(prefix + TOKEN));
            assertThrows(
                    IllegalArgumentException.class, () -> client.fetchTeamImport("a".repeat(39)));
            assertThrows(
                    IllegalArgumentException.class, () -> client.fetchTeamImport("a".repeat(81)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://cc-web:3000", "http://10.8.0.1:3000"})
    void nonLoopbackHttpRequiresExplicitOptIn(String base) {
        assertThrows(
                IllegalArgumentException.class, () -> new WebEventApiClient(base, false, 1, 1));
        try (var client = new WebEventApiClient(base, true, 1, 1)) {
            assertFalse(client.hasCredentials());
        }
    }

    @Test
    void importsByTokenWithOptionalHmacAndRequiresHmacForRosterAndResults() throws Exception {
        String id = UUID.randomUUID().toString();
        String secret = "0123456789abcdef".repeat(2);
        byte[] response =
                """
                {"event":{"id":"%s","slug":"s4cc","title":"Test","games":[{"key":"Bingo","label":"Bingo"}],"roundMultipliers":[1]},
                 "teams":[{"name":"Red","colorName":"red","colorHex":"#B02E26","members":[{"username":"Alice","uuid":"%s","isSubstitute":true}]}]}
                """
                        .formatted(id, UUID.randomUUID())
                        .getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var paths = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var headers = new java.util.concurrent.atomic.AtomicReference<Headers>();
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        paths.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
                        headers.set(exchange.getRequestHeaders());
                        exchange.sendResponseHeaders(200, response.length);
                        exchange.getResponseBody().write(response);
                    }
                });
        String base = "http://cc-web:3000";
        ProxySelector previous = ProxySelector.getDefault();
        server.start();
        try {
            // The proxy receives absolute request URIs without resolving the Docker hostname.
            ProxySelector.setDefault(ProxySelector.of(server.getAddress()));
            try (var bearer = new WebEventApiClient(base, true, 2, 5);
                    var client = new WebEventApiClient(base, "core", secret, true, 2, 5)) {
                assertFalse(bearer.hasCredentials());
                assertThrows(IllegalStateException.class, () -> bearer.fetchEventRoster(id));
                assertThrows(
                        IllegalStateException.class,
                        () -> bearer.submitResults(Path.of("results.json")));
                assertThrows(
                        IllegalArgumentException.class, () -> client.fetchEventRoster("1-1-1-1-1"));
                assertTrue(client.hasCredentials());
                String prefix = "/api/internal/championships/team-import/";
                assertEquals(
                        id,
                        bearer.fetchTeamImport("https://other.example" + prefix + TOKEN)
                                .event()
                                .id());
                assertNull(headers.get().getFirst("X-CC-Signature"));
                assertEquals(id, bearer.fetchTeamImport(TOKEN).event().id());
                assertNull(headers.get().getFirst("X-CC-Key-Id"));
                assertEquals(id, client.fetchTeamImport(TOKEN).event().id());
                assertSignedGet(prefix + TOKEN, headers.get(), secret);
                var roster = client.fetchEventRoster(id);
                assertTrue(roster.teams().getFirst().members().getFirst().isSubstitute());
                String path = "/api/internal/championships/events/" + id + "/roster";
                String tokenGet = "GET " + base + prefix + TOKEN;
                assertEquals(List.of(tokenGet, tokenGet, tokenGet, "GET " + base + path), paths);
                assertSignedGet(path, headers.get(), secret);
                assertThrows(
                        IllegalStateException.class,
                        () -> client.fetchEventRoster(UUID.randomUUID().toString()));
            }
        } finally {
            ProxySelector.setDefault(previous);
            server.stop(0);
        }
    }

    private static void assertSignedGet(String path, Headers headers, String secret)
            throws Exception {
        assertEquals("core", headers.getFirst("X-CC-Key-Id"));
        String canonical =
                String.join(
                        "\n",
                        "GET",
                        path,
                        headers.getFirst("X-CC-Timestamp"),
                        headers.getFirst("X-CC-Request-Id"),
                        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        assertEquals(
                HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8))),
                headers.getFirst("X-CC-Signature"));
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

    @Test
    void resultConflictExplainsPublicationAndKeepsResolutionOnWire(
            @org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var wire = new java.util.concurrent.atomic.AtomicReference<String>();
        server.createContext(
                "/",
                exchange -> {
                    try (exchange) {
                        wire.set(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        exchange.sendResponseHeaders(409, -1);
                    }
                });
        server.start();
        try (var client =
                new WebEventApiClient(
                        "http://127.0.0.1:" + server.getAddress().getPort(),
                        "core",
                        "a".repeat(32),
                        true,
                        2,
                        5)) {
            Path exported =
                    java.nio.file.Files.writeString(
                            directory.resolve("result.json"),
                            "{\"finaleResolution\":\"FORCE_WIN\"}");
            var failure =
                    assertThrows(
                            WebEventApiClient.ResultsAlreadyPublished.class,
                            () -> client.submitResults(exported));
            assertTrue(failure.getMessage().contains("already published on cc-web"));
            assertEquals(
                    "FORCE_WIN",
                    JsonParser.parseString(wire.get())
                            .getAsJsonObject()
                            .get("finaleResolution")
                            .getAsString());
        } finally {
            server.stop(0);
        }
    }
}

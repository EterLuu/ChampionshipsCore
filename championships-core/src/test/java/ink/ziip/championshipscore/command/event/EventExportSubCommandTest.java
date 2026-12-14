package ink.ziip.championshipscore.command.event;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.event.EventStateStore;
import ink.ziip.championshipscore.api.event.EventTeamImport;
import ink.ziip.championshipscore.api.rank.ChampionshipArchiveSnapshot;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

@ExtendWith(ConfigurationStateExtension.class)
class EventExportSubCommandTest {
    @Test
    void previewIsLocalAndOnlySuccessfulSignedUploadArchives(@TempDir Path directory)
            throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "dataFolder", directory.toFile());
        set(plugin, "logger", Logger.getAnonymousLogger());
        var store = new EventStateStore(plugin);
        store.save(
                new EventTeamImport.Event(
                        UUID.randomUUID().toString(),
                        "s4cc",
                        "Final",
                        "READY",
                        List.of(new EventTeamImport.Game("Bingo", null, "Bingo")),
                        List.of(1D)));
        var active = store.load();
        var snapshot =
                new ChampionshipArchiveSnapshot(
                        List.of(),
                        List.of(new ChampionshipArchiveSnapshot.TeamScore("Red", 1, 42, List.of())),
                        List.of());
        var command = new EventExportSubCommand(plugin);
        EventMessages.EVENT_EXPORT_COMPLETED = "saved %file%";
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var uploads = new CopyOnWriteArrayList<String>();
        server.createContext(
                "/api/internal/championships/results",
                exchange -> {
                    try (exchange) {
                        if ("POST".equals(exchange.getRequestMethod())
                                && exchange.getRequestHeaders().getFirst("X-CC-Signature") != null)
                            uploads.add(
                                    new String(
                                            exchange.getRequestBody().readAllBytes(),
                                            StandardCharsets.UTF_8));
                        exchange.sendResponseHeaders(uploads.size() == 1 ? 503 : 204, -1);
                    }
                });
        server.start();
        try {
            CCConfig.WEB_LEADERBOARD_SYNC_ENABLED = false;
            CCConfig.WEB_LEADERBOARD_SYNC_BASE_URL =
                    "http://127.0.0.1:" + server.getAddress().getPort();
            CCConfig.WEB_LEADERBOARD_SYNC_KEY_ID = "core";
            CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET = "";
            CCConfig.WEB_LEADERBOARD_SYNC_CONNECT_TIMEOUT_SECONDS = 2;
            CCConfig.WEB_LEADERBOARD_SYNC_REQUEST_TIMEOUT_SECONDS = 5;
            assertFalse(command.write(store, active, snapshot, "Red").warning());
            CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET = "a".repeat(32);
            var preview = command.write(store, active, snapshot, null);
            assertFalse(preview.warning());
            var exported = directory.resolve("exports/s4cc-results.json");
            assertTrue(preview.message().contains(exported.toString()));
            assertTrue(
                    JsonParser.parseString(Files.readString(exported))
                            .getAsJsonObject()
                            .get("championTeamName")
                            .isJsonNull());
            assertTrue(uploads.isEmpty());
            var failed = command.write(store, active, snapshot, "Red");
            assertTrue(failed.warning());
            assertTrue(failed.message().contains("503"));
            assertTrue(failed.message().contains(exported.toString()));
            assertTrue(failed.message().contains("/cc event export Red"));
            assertFalse(store.load().archived());
            assertFalse(command.write(store, active, snapshot, "Red").warning());
            assertTrue(store.load().archived());
            assertEquals(2, uploads.size());
            assertEquals(uploads.getFirst(), uploads.getLast());
            assertEquals(
                    "Red",
                    JsonParser.parseString(uploads.getFirst())
                            .getAsJsonObject()
                            .get("championTeamName")
                            .getAsString());
        } finally {
            server.stop(0);
        }
    }
}

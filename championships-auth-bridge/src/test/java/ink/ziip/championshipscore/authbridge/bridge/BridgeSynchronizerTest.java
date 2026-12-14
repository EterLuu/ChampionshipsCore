package ink.ziip.championshipscore.authbridge.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import ink.ziip.championshipscore.auth.AuthAdmissionOwner;
import ink.ziip.championshipscore.auth.AuthSyncLoop.Outcome;
import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.authbridge.model.BridgeControlPlayer;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

class BridgeSynchronizerTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final Pattern THROUGH = Pattern.compile("\"through\":\"(\\d+)\"");

    @Nested
    class RemoveUnknownAllowlist {
        private BridgeSynchronizer synchronizer() {
            return new BridgeSynchronizer(
                    null,
                    null,
                    null,
                    null,
                    "",
                    "",
                    new BridgeUuidResolver(Duration.ofSeconds(1), Duration.ofSeconds(1)),
                    AuthAdmissionOwner.PROXY,
                    new BanPresentation("", "", "", "raw", "UTC"));
        }

        @Test
        void buildsExplicitUsernameAndUuidAllowlist() {
            UUID uuidA = UUID.randomUUID();
            UUID uuidB = UUID.randomUUID();
            BridgeControlPlayer first =
                    new BridgeControlPlayer(
                            UUID.randomUUID().toString(),
                            "Notch",
                            null,
                            "UUID",
                            uuidA.toString(),
                            null,
                            null);
            BridgeControlPlayer second =
                    new BridgeControlPlayer(
                            UUID.randomUUID().toString(),
                            "EterLzb",
                            null,
                            "UUID",
                            uuidB.toString(),
                            null,
                            null);

            BridgeSynchronizer.RemoveUnknownAllowlist allowlist =
                    synchronizer().parseRemoveUnknownAllowlist(List.of(first, second));

            assertEquals(Set.of("notch", "eterlzb"), allowlist.usernames());
            assertEquals(Set.of(uuidA, uuidB), allowlist.uuids());
        }

        @Test
        void rejectsDuplicateNamesAccountsOrUuidsBeforeChangingData() {
            BridgeControlPlayer first =
                    new BridgeControlPlayer(
                            UUID.randomUUID().toString(),
                            "Notch",
                            null,
                            "UUID",
                            UUID.randomUUID().toString(),
                            null,
                            null);
            BridgeControlPlayer duplicateName =
                    new BridgeControlPlayer(
                            UUID.randomUUID().toString(),
                            "notch",
                            null,
                            "UUID",
                            UUID.randomUUID().toString(),
                            null,
                            null);

            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            synchronizer()
                                    .parseRemoveUnknownAllowlist(List.of(first, duplicateName)));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> synchronizer().parseRemoveUnknownAllowlist(List.of(first, first)));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            synchronizer()
                                    .parseRemoveUnknownAllowlist(
                                            List.of(
                                                    first,
                                                    new BridgeControlPlayer(
                                                            UUID.randomUUID().toString(),
                                                            "Other",
                                                            null,
                                                            "UUID",
                                                            first.minecraftUuid(),
                                                            null,
                                                            null))));
        }
    }

    @Nested
    class CursorResynchronization {
        @Test
        void restoredWebsiteCursorRebuildsFromTheSnapshotAndReplaysFromTheStart() throws Exception {
            File file = Files.createTempFile("authbridge-state", ".yml").toFile();
            List<String> acknowledgements = Collections.synchronizedList(new ArrayList<>());
            List<String> changeCursors = Collections.synchronizedList(new ArrayList<>());
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            // The website was restored from a backup taken before outbox id 120 existed.
            server.createContext(
                    "/api/internal/bridge/ack",
                    exchange -> {
                        Matcher through =
                                THROUGH.matcher(
                                        new String(
                                                exchange.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8));
                        String cursor = through.find() ? through.group(1) : "";
                        acknowledgements.add(cursor);
                        if ("120".equals(cursor))
                            json(
                                    exchange,
                                    409,
                                    "{\"message\":\"CURSOR_AHEAD_OF_OUTBOX\",\"statusCode\":409}");
                        else {
                            exchange.sendResponseHeaders(204, -1);
                            exchange.close();
                        }
                    });
            server.createContext(
                    "/api/internal/bridge/snapshot",
                    exchange ->
                            json(
                                    exchange,
                                    200,
                                    "{\"players\":[],\"bans\":[{\"accountId\":\""
                                            + UUID.randomUUID()
                                            + "\",\"username\":\"Banned\",\"reason\":\"cheating\","
                                            + "\"expiresAt\":null}]}"));
            server.createContext(
                    "/api/internal/bridge/control-job",
                    exchange -> json(exchange, 200, "{\"job\":null}"));
            server.createContext(
                    "/api/internal/bridge/changes",
                    exchange -> {
                        String after =
                                exchange.getRequestURI()
                                        .getQuery()
                                        .replaceAll("^after=([^&]*).*$", "$1");
                        changeCursors.add(after);
                        json(exchange, 200, "{\"changes\":[],\"nextCursor\":\"" + after + "\"}");
                    });
            server.start();
            try {
                LocalAccessState state = new LocalAccessState(file);
                // Created after the backup: the restored website will never revoke these.
                state.recordIdentity(
                        "Stale", UUID.randomUUID().toString(), UUID.randomUUID().toString());
                state.ban("StaleBan", "old", null);
                state.markBindingSnapshotApplied();
                state.advance("120");
                BridgeSynchronizer synchronizer =
                        new BridgeSynchronizer(
                                plugin(),
                                new BridgeApiClient(
                                        "http://127.0.0.1:" + server.getAddress().getPort(),
                                        "cc-core",
                                        SECRET,
                                        false,
                                        Duration.ofSeconds(2),
                                        Duration.ofSeconds(2)),
                                null,
                                state,
                                "",
                                "",
                                new BridgeUuidResolver(
                                        Duration.ofSeconds(1), Duration.ofSeconds(1)),
                                AuthAdmissionOwner.PROXY,
                                new BanPresentation("", "", "", "raw", "UTC"));

                synchronizer.run();

                assertTrue(state.resynchronizing());
                assertEquals("0", state.cursor());
                assertNull(state.pendingAcknowledgement());
                assertFalse(state.bindingSnapshotApplied());
                assertTrue(state.hasIdentity("Stale"), "logins keep working until the snapshot");

                synchronizer.run();

                Instant now = Instant.now();
                assertFalse(state.resynchronizing());
                assertTrue(state.bindingSnapshotApplied());
                assertFalse(state.hasIdentity("Stale"));
                assertNull(state.activeBan("StaleBan", now));
                assertNotNull(state.activeBan("Banned", now));
                assertEquals(List.of("120", "0"), acknowledgements);
                assertEquals(List.of("0"), changeCursors);
                assertFalse(new LocalAccessState(file).resynchronizing());
            } finally {
                server.stop(0);
                Files.deleteIfExists(file.toPath());
            }
        }
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static Plugin plugin() {
        return plugin(Logger.getLogger("authbridge-test"));
    }

    private static Plugin plugin(Logger logger) {
        return (Plugin)
                Proxy.newProxyInstance(
                        Plugin.class.getClassLoader(),
                        new Class<?>[] {Plugin.class},
                        (proxy, method, arguments) ->
                                "getLogger".equals(method.getName()) ? logger : null);
    }

    @ParameterizedTest
    @CsvSource({"snapshot,502", "control-job,504", "control-jobs,429", "ack,503", "changes,500"})
    void throttlesProxyOutagesWithoutChangingDurableState(
            String endpoint, int status, @TempDir Path dir) throws Exception {
        Path file = dir.resolve("state.yml");
        var state = new LocalAccessState(file.toFile());
        state.recordIdentity("Player", UUID.randomUUID().toString());
        state.advance("42");
        if (!endpoint.equals("ack")) state.confirmAcknowledged("42");
        if (!endpoint.equals("snapshot")) state.markBindingSnapshotApplied();
        if (endpoint.equals("control-jobs")) {
            String job = UUID.randomUUID().toString();
            state.beginMaintenance(job);
            state.stageControlCompletion(job, Map.of("changed", 1));
        }
        String before = Files.readString(file);
        List<LogRecord> records = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setFilter(
                record -> {
                    records.add(record);
                    return false;
                });
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String prefix = "/api/internal/bridge/";
        if (endpoint.equals("changes"))
            server.createContext(prefix + "control-job", e -> json(e, 200, "{}"));
        server.createContext(
                prefix + endpoint,
                e -> {
                    if (requests.incrementAndGet() <= 2)
                        json(e, status, "<html>Gateway unavailable</html>");
                    else json(e, 401, "{\"message\":\"INVALID_KEY\"}");
                });
        server.start();
        Duration timeout = Duration.ofSeconds(2);
        try (var client = api(server);
                var resolver = new BridgeUuidResolver(timeout, timeout)) {
            var sync = sync(client, state, resolver, plugin(logger));
            assertEquals(Outcome.FAILED, sync.syncOnce(Duration.ZERO));
            assertEquals(Outcome.FAILED, sync.syncOnce(Duration.ZERO));
            assertEquals(2, requests.get());
            assertEquals(1, records.size());
            LogRecord warning = records.getFirst();
            assertEquals(Level.WARNING, warning.getLevel());
            assertTrue(warning.getMessage().contains("web service unavailable"));
            assertNull(warning.getThrown());

            // Authentication errors still need a diagnostic even during the throttle window.
            assertEquals(Outcome.FAILED, sync.syncOnce(Duration.ZERO));
            assertEquals(2, records.size());
            var failure = assertInstanceOf(BridgeApiException.class, records.getLast().getThrown());
            assertEquals(401, failure.status());
            assertEquals("INVALID_KEY", failure.code());
            assertEquals("42", state.cursor());
            assertFalse(state.resynchronizing());
            assertTrue(state.hasIdentity("Player"));
            assertEquals(before, Files.readString(file));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void checkpointsSuccessfulPrefixBeforeRetryAndPersistsBeforeAck(@TempDir Path dir)
            throws Exception {
        File file = dir.resolve("state.yml").toFile();
        var state = new LocalAccessState(file);
        state.markBindingSnapshotApplied();
        state.setAuthVersion("Player", 7);
        List<String> queries = Collections.synchronizedList(new ArrayList<>());
        List<String> persistedAcks = Collections.synchronizedList(new ArrayList<>());
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String prefix = "/api/internal/bridge/";
        server.createContext(prefix + "control-job", e -> json(e, 200, "{}"));
        server.createContext(
                prefix + "changes",
                e -> {
                    String query = e.getRequestURI().getQuery();
                    queries.add(query);
                    String changes =
                            query.startsWith("after=0&")
                                    ? """
                                    {"id":"1","authmeUsername":"Player","uuidSource":"OFFLINE","operation":"WHITELISTED","accountId":"%1$s"},
                                    {"id":"2","authmeUsername":"Other","operation":"BANNED","accountId":"%1$s","reason":"rule"},
                                    {"id":"3","authmeUsername":"Failed","operation":"UNKNOWN","accountId":"%1$s"}
                                    """
                                            .formatted(UUID.randomUUID())
                                    : "";
                    json(e, 200, "{\"changes\":[" + changes + "],\"nextCursor\":\"3\"}");
                });
        server.createContext(
                prefix + "ack",
                e -> {
                    var disk = new LocalAccessState(file);
                    persistedAcks.add(disk.pendingAcknowledgement().cursor());
                    json(e, 200, "{}");
                });
        server.start();
        Duration wait = Duration.ofSeconds(20);
        try (var client = api(server);
                var resolver = new BridgeUuidResolver(wait, wait)) {
            assertEquals(Outcome.FAILED, sync(client, state, resolver).syncOnce(wait));
            var restored = new LocalAccessState(file);
            assertEquals("2", restored.cursor());
            assertEquals("2", restored.pendingAcknowledgement().cursor());
            assertEquals(7, restored.authVersion("Player"));
            assertTrue(restored.hasIdentity("Player"));
            assertNotNull(restored.activeBan("Other", Instant.now()));
            assertTrue(persistedAcks.isEmpty());
            var resumed = sync(client, restored, resolver);
            assertEquals(Outcome.CAUGHT_UP, resumed.syncOnce(wait));
            assertEquals(List.of("2", "3"), persistedAcks);
            assertNull(new LocalAccessState(file).pendingAcknowledgement());
            assertEquals(Outcome.CAUGHT_UP, resumed.syncOnce(wait));
            assertEquals(
                    List.of(
                            "after=0&limit=100",
                            "after=2&limit=100",
                            "after=3&limit=100&waitMs=20000"),
                    queries);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void bridgeLoopDrainsFullPageAndInterruptsLongPoll(@TempDir Path dir) throws Exception {
        var state = new LocalAccessState(dir.resolve("state.yml").toFile());
        state.markBindingSnapshotApplied();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        List<String> queries = Collections.synchronizedList(new ArrayList<>());
        String page =
                java.util.stream.IntStream.rangeClosed(1, 100)
                        .mapToObj(
                                i ->
                                        """
                                        {"id":"%s","authmeUsername":"Player","uuidSource":"OFFLINE","operation":"WHITELISTED","accountId":"%s"}
                                        """
                                                .formatted(i, UUID.randomUUID()))
                        .collect(java.util.stream.Collectors.joining(","));
        server.createContext("/api/internal/bridge/control-job", e -> json(e, 200, "{}"));
        server.createContext("/api/internal/bridge/ack", e -> json(e, 200, "{}"));
        server.createContext(
                "/api/internal/bridge/changes",
                e -> {
                    queries.add(e.getRequestURI().getQuery());
                    if (queries.size() == 3) {
                        started.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    json(
                            e,
                            200,
                            "{\"changes\":["
                                    + (queries.size() == 1 ? page : "")
                                    + "],\"nextCursor\":\"100\"}");
                });
        server.start();
        try (var client = api(server);
                var resolver =
                        new BridgeUuidResolver(Duration.ofSeconds(1), Duration.ofSeconds(1));
                var loop = new BridgeSyncLoop(sync(client, state, resolver), 10, 20)) {
            loop.start();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertEquals(
                    List.of(
                            "after=0&limit=100",
                            "after=100&limit=100",
                            "after=100&limit=100&waitMs=20000"),
                    queries);
            org.junit.jupiter.api.Assertions.assertTimeout(Duration.ofSeconds(2), loop::close);
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    private static BridgeApiClient api(HttpServer server) {
        return new BridgeApiClient(
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "cc-core",
                SECRET,
                false,
                Duration.ofSeconds(2),
                Duration.ofSeconds(2));
    }

    private static BridgeSynchronizer sync(
            BridgeApiClient client, LocalAccessState state, BridgeUuidResolver resolver) {
        return sync(client, state, resolver, plugin());
    }

    private static BridgeSynchronizer sync(
            BridgeApiClient client,
            LocalAccessState state,
            BridgeUuidResolver resolver,
            Plugin plugin) {
        return new BridgeSynchronizer(
                plugin,
                client,
                null,
                state,
                "",
                "",
                resolver,
                AuthAdmissionOwner.PROXY,
                new BanPresentation("", "", "", "raw", "UTC"));
    }
}

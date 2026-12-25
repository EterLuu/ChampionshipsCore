package ink.ziip.championshipscore.authproxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

class ProxyLoginResolverTest {
    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final String UUID = "11111111-1111-4111-8111-111111111111";

    @TempDir Path tempDirectory;

    @Test
    void usesPersistedAllowedUuidAfterWebBecomesUnavailableAndAfterProxyRestart() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/internal/bridge/login-profile/Player",
                exchange ->
                        respond(
                                exchange,
                                200,
                                "{\"status\":\"ALLOWED\",\"uuid\":\"" + UUID + "\"}"));
        server.start();
        Path cache = tempDirectory.resolve("persisted.properties");
        ProxyIdentityClient client = client(server.getAddress().getPort());
        var state = new ProxyAccessState(cache.toFile());
        ProxyLoginResolver resolver = resolver(client, state);

        assertEquals(UUID, resolver.lookup("Player").uuid);
        server.stop(0);

        assertEquals(UUID, resolver.lookup("Player").uuid);
        state.close();
        assertEquals(
                UUID,
                resolver(
                                client(server.getAddress().getPort()),
                                new ProxyAccessState(cache.toFile()))
                        .lookup("Player")
                        .uuid);
    }

    @Test
    void neverFallsBackForAuthenticationFailures() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger requests = new AtomicInteger();
        server.createContext(
                "/api/internal/bridge/login-profile/Player",
                exchange -> {
                    if (requests.getAndIncrement() == 0) {
                        respond(
                                exchange,
                                200,
                                "{\"status\":\"ALLOWED\",\"uuid\":\"" + UUID + "\"}");
                    } else {
                        respond(exchange, 401, "{}");
                    }
                });
        server.start();
        try (var state =
                new ProxyAccessState(tempDirectory.resolve("unauthorized.properties").toFile())) {
            ProxyLoginResolver resolver = resolver(client(server.getAddress().getPort()), state);
            assertEquals(UUID, resolver.lookup("Player").uuid);
            assertThrows(
                    ProxyIdentityClient.BridgeHttpException.class, () -> resolver.lookup("Player"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsUnknownPlayersWhileWebIsUnavailable() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        int port = server.getAddress().getPort();
        server.stop(0);

        ProxyLoginResolver resolver =
                resolver(
                        client(port),
                        new ProxyAccessState(tempDirectory.resolve("unknown.properties").toFile()));
        assertThrows(IOException.class, () -> resolver.lookup("UnknownPlayer"));
    }

    @Test
    void neverFallsBackToAStaleBotAdmissionWhenWebIsUnavailable() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/internal/bridge/login-profile/autobot00",
                exchange ->
                        respond(
                                exchange,
                                200,
                                "{\"status\":\"ALLOWED\",\"uuid\":\""
                                        + UUID
                                        + "\",\"bot\":true,\"allowedCidrs\":[\"10.20.0.0/16\"]}"));
        server.start();
        try (var state =
                new ProxyAccessState(tempDirectory.resolve("bot-outage.properties").toFile())) {
            ProxyIdentityClient client = client(server.getAddress().getPort());
            ProxyLoginResolver resolver = resolver(client, state);
            assertEquals(UUID, resolver.lookup("autobot00").uuid);
            server.stop(0);
            assertThrows(IOException.class, () -> resolver.lookup("autobot00"));
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"status\":\"ALLOWED\"",
                "{\"status\":[]}",
                "{\"status\":\"ALLOWED\",\"uuid\":11111111111141118111111111111111}",
                "{\"status\":\"ALLOWED\",\"uuid\":\"%s\",\"bot\":\"true\",\"allowedCidrs\":[]}",
                "{\"status\":\"ALLOWED\",\"uuid\":\"%s\"} {}",
                "null"
            })
    void malformedSuccessNeverUsesCachedGrant(String body) throws Exception {
        var server = newServer();
        server.createContext("/", e -> respond(e, 200, body.replace("%s", UUID)));
        server.start();
        try (var state = seeded("Player");
                var client = client(server.getAddress().getPort())) {
            var resolver = resolver(client, state);
            var failure = assertThrows(Exception.class, () -> resolver.lookup("Player"));
            org.junit.jupiter.api.Assertions.assertFalse(
                    ProxyIdentityClient.isServiceUnavailable(failure));
            assertEquals(UUID, state.cachedProfile("Player", Duration.ZERO, Instant.now()).uuid);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void connectTimeoutUsesCachedGrantButPayloadIoDoesNot() throws Exception {
        try (var state = seeded("Player");
                var client = client(1)) {
            var resolver = resolver(client, state);
            var timeout = new java.net.http.HttpConnectTimeoutException("connect timeout");
            var transport = new ProxyIdentityClient.TransportException(timeout);
            assertEquals(UUID, resolver.fallback("Player", transport).uuid);
            assertThrows(IOException.class, () -> resolver.fallback("Player", new IOException()));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503, 0})
    void serviceOutagesAndReadTimeoutUseCachedGrant(int status) throws Exception {
        var server = newServer();
        server.createContext(
                "/",
                e -> {
                    if (status == 0) return;
                    respond(e, status, "{}");
                });
        server.start();
        try (var state = seeded("Player");
                var client = client(server.getAddress().getPort())) {
            assertEquals(UUID, resolver(client, state).lookup("Player").uuid);
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"BANNED", "REVOKED", "UNBOUND", "MAINTENANCE"})
    void feedWinsOverInFlightApproval(String denial) throws Exception {
        var server = newServer();
        try (var state = seeded("Player");
                var client = client(server.getAddress().getPort())) {
            server.createContext(
                    "/",
                    e -> {
                        var batch = new ProxyIdentityClient.ProxyChangeBatch();
                        batch.nextCursor = "1";
                        batch.maintenance = denial.equals("MAINTENANCE");
                        var change = new ProxyIdentityClient.ProxyChange();
                        change.authmeUsername = "pLAYER";
                        change.operation = denial;
                        batch.changes = batch.maintenance ? List.of() : List.of(change);
                        state.applyChanges(batch, Instant.now());
                        respond(e, 200, "{\"status\":\"ALLOWED\",\"uuid\":\"" + UUID + "\"}");
                    });
            server.start();
            assertEquals(denial, resolver(client, state).lookup("Player").status);
            assertEquals(
                    denial, state.cachedProfile("Player", Duration.ZERO, Instant.now()).status);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void maintenanceCycleInvalidatesEvenAnApparentlyUnchangedGrant() throws Exception {
        var server = newServer();
        var requests = new AtomicInteger();
        String latest = java.util.UUID.randomUUID().toString();
        try (var state = seeded("Player");
                var client = client(server.getAddress().getPort())) {
            server.createContext(
                    "/",
                    exchange -> {
                        String uuid = latest;
                        if (requests.incrementAndGet() == 1) {
                            var batch = new ProxyIdentityClient.ProxyChangeBatch();
                            batch.changes = List.of();
                            batch.maintenance = true;
                            batch.nextCursor = "1";
                            state.applyChanges(batch, Instant.now());
                            batch.maintenance = false;
                            batch.nextCursor = "2";
                            state.applyChanges(batch, Instant.now());
                            uuid = UUID;
                        }
                        respond(
                                exchange,
                                200,
                                "{\"status\":\"ALLOWED\",\"uuid\":\"" + uuid + "\"}");
                    });
            server.start();
            assertEquals(latest, resolver(client, state).lookup("Player").uuid);
            assertEquals(2, requests.get());
            assertEquals(latest, state.cachedProfile("Player", Duration.ZERO, Instant.now()).uuid);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void nullRecordRejectsEntireFeedPage() throws Exception {
        try (var state = seeded("Player")) {
            var batch = new ProxyIdentityClient.ProxyChangeBatch();
            batch.nextCursor = "1";
            batch.maintenance = false;
            batch.changes = List.of();
            state.applyChanges(batch, Instant.now());
            batch.nextCursor = "2";
            batch.changes = java.util.Collections.singletonList(null);
            assertThrows(
                    IllegalArgumentException.class, () -> state.applyChanges(batch, Instant.now()));
            assertEquals("1", state.cursor());
        }
    }

    @Test
    void compactLiveUuidIsCanonicalAndLegacyBotCannotFallBack() throws Exception {
        var server = newServer();
        server.createContext(
                "/",
                e ->
                        respond(
                                e,
                                200,
                                "{\"status\":\"ALLOWED\",\"uuid\":\""
                                        + UUID.replace("-", "")
                                        + "\"}"));
        server.start();
        try (var state = seeded("Player");
                var client = client(server.getAddress().getPort())) {
            var resolver = resolver(client, state);
            assertEquals(UUID, resolver.lookup("autobot_01").uuid);
            assertEquals(UUID, resolver.lookup("Player").uuid);
            server.stop(0);
            assertThrows(IOException.class, () -> resolver.lookup("autobot_01"));
            assertEquals(UUID, resolver.lookup("Player").uuid);
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer newServer() throws IOException {
        return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    private ProxyAccessState seeded(String name) {
        var state = new ProxyAccessState(tempDirectory.resolve("seed.properties").toFile());
        var grant = new ProxyIdentityClient.LoginProfile();
        grant.status = "ALLOWED";
        grant.uuid = UUID;
        state.recordLiveProfile(name, grant, Instant.now());
        return state;
    }

    private static ProxyLoginResolver resolver(ProxyIdentityClient client, ProxyAccessState state) {
        Logger logger = Logger.getLogger("proxy-login-resolver-test-" + System.nanoTime());
        logger.setUseParentHandlers(false);
        return new ProxyLoginResolver(client, state, true, Duration.ZERO, logger);
    }

    private static ProxyIdentityClient client(int port) {
        return new ProxyIdentityClient(
                "http://127.0.0.1:" + port,
                "proxy-a",
                SECRET,
                false,
                Duration.ofMillis(250),
                Duration.ofMillis(500));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}

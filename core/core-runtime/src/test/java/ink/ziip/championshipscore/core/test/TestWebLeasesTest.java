package ink.ziip.championshipscore.core.test;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import ink.ziip.championshipscore.auth.TestLeaseToken;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.test.auth.TestBotIdentityClient;
import ink.ziip.championshipscore.support.TestLeaseFixture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

@ExtendWith(ConfigurationStateExtension.class)
class TestWebLeasesTest {
    private static final String SECRET = "local-test-only-lease-issuer-with-32-bytes";
    private final TestSessionManager manager = new TestSessionManager(null);
    private final List<List<String>> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch requested = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final TestRoster roster = TestRoster.fromBotUsernames(TestRoster.defaultBotUsernames());
    private HttpServer server;
    private TestSession session;
    private volatile boolean mismatch;
    private volatile String leaseSecret = TestLeaseToken.deriveSecretFromCoreSecret(SECRET);
    private volatile String receivedKeyId;
    private volatile String receivedServerId;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/internal/test/bots/leases", this::issue);
        server.start();
        CCConfig.TEST_ENABLED = true;
        CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET = SECRET;
        CCConfig.TEST_IDENTITY_BASE_URL = "http://127.0.0.1:" + server.getAddress().getPort();
        session =
                manager.createSession(
                        TestSessionMode.SINGLE_GAME,
                        roster,
                        new TestSessionPlan("bingo", "area", "idle"));
    }

    @AfterEach
    void close() {
        release.countDown();
        manager.closeActiveSession();
        server.stop(0);
    }

    @Test
    void coreSecretAloneSignsRequestsAndVerifiesDerivedLeases() throws Exception {
        CCConfig.WEB_LEADERBOARD_SYNC_ENABLED = false;
        CCConfig.WEB_LEADERBOARD_SYNC_BASE_URL = CCConfig.TEST_IDENTITY_BASE_URL;
        leaseSecret = SECRET;
        CCConfig.TEST_IDENTITY_BASE_URL = " ";
        release.countDown();
        assertThrows(ExecutionException.class, this::register);
        assertEquals(0, session.identities().size());
        leaseSecret = TestLeaseToken.deriveSecretFromCoreSecret(SECRET);
        assertEquals(64, register());
        assertEquals("cc-core", receivedKeyId);
        assertEquals("cc-core", receivedServerId);
    }

    @Test
    void httpOptInFollowsTheInheritedEndpointOnly() {
        CCConfig.WEB_LEADERBOARD_SYNC_BASE_URL = "http://cc-web:3000";
        CCConfig.WEB_LEADERBOARD_SYNC_ALLOW_INSECURE_PRIVATE_HTTP = true;
        CCConfig.TEST_IDENTITY_ALLOW_INSECURE_PRIVATE_HTTP = false;
        CCConfig.TEST_IDENTITY_BASE_URL = "";
        try (var ignored = TestBotIdentityClient.configured()) {}
        CCConfig.TEST_IDENTITY_BASE_URL = "http://another-host:3000";
        assertThrows(IllegalArgumentException.class, TestBotIdentityClient::configured);
    }

    @Test
    void repeatedRequestsShareWorkButADeveloperSeatNeedsAFreshLeaseAfterReturn() throws Exception {
        var first = manager.registerWebLeases();
        assertTrue(requested.await(5, TimeUnit.SECONDS));
        var duplicate = manager.registerWebLeases();
        assertEquals(0, manager.status().webLeases());
        release.countDown();
        assertEquals(64, first.toCompletableFuture().get(5, TimeUnit.SECONDS));
        assertEquals(64, duplicate.toCompletableFuture().get(5, TimeUnit.SECONDS));
        assertEquals(64, register());
        assertEquals(1, requests.size());
        assertEquals("cc-core", receivedKeyId);
        assertEquals("cc-core", receivedServerId);
        UUID other = id("autobot01");
        var now = Instant.now();
        var attempt = manager.observePreLogin("autobot01", other, now);
        manager.confirmAuthMeLogin(attempt.binding(), "autobot01", now);
        UUID developer = UUID.randomUUID();
        String name = roster.replaceWithDeveloper(1, developer, "developer");
        session.identities().revokeUsername(name);
        assertFalse(manager.hasUsableReconnectLease(name, id(name)));
        roster.removeDeveloper(1, developer);
        assertEquals(64, register());
        assertEquals(2, requests.size());
        assertEquals(List.of(name), requests.get(1));
        assertTrue(manager.hasUsableReconnectLease(name, id(name)));
        assertTrue(manager.isAuthenticatedTestIdentity("autobot01", other));
    }

    @Test
    void aDelayedReplyCannotReinstateABotReplacedDuringSigning() throws Exception {
        var pending = manager.registerWebLeases();
        assertTrue(requested.await(5, TimeUnit.SECONDS));
        var name = roster.replaceWithDeveloper(1, UUID.randomUUID(), "developer");
        release.countDown();
        assertThrows(
                ExecutionException.class,
                () -> pending.toCompletableFuture().get(5, TimeUnit.SECONDS));
        assertEquals(0, session.identities().size());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        TestLeaseFixture.grant(
                                manager,
                                name,
                                id(name),
                                Instant.now().plusSeconds(60),
                                Instant.now()));
        assertEquals(63, register());
        assertNull(session.identities().snapshot(name));
        assertFalse(manager.requiresTestDisconnect("autobot01", id("autobot01")));
    }

    @Test
    void mismatchedTokenAtTheEndCannotAdmitPartOfTheBatchAndBlockRetry() throws Exception {
        mismatch = true;
        release.countDown();
        assertThrows(ExecutionException.class, this::register);
        assertTrue(manager.status().leaseFailed());
        assertEquals(0, session.identities().size());
        mismatch = false;
        assertEquals(64, register());
        assertFalse(manager.status().leaseFailed());
    }

    @Test
    void aReplyForAClosedSessionCannotAffectItsSuccessor() throws Exception {
        var pending = manager.registerWebLeases();
        assertTrue(requested.await(5, TimeUnit.SECONDS));
        manager.closeActiveSession();
        var current = manager.createSession(TestSessionMode.SINGLE_GAME, roster);
        release.countDown();
        assertThrows(
                ExecutionException.class,
                () -> pending.toCompletableFuture().get(5, TimeUnit.SECONDS));
        assertEquals(0, current.identities().size());
        assertFalse(manager.status().leaseFailed());
    }

    @Test
    void observationKeepsSignedViewersSeparateFromTheWebBatch() throws Exception {
        manager.closeActiveSession();
        session =
                manager.createSession(
                        TestSessionMode.OBSERVE,
                        TestRoster.observe(TestRoster.arbitraryBotUsernames("autobot", 0, 28)));
        var pending = manager.registerWebLeases();
        assertTrue(requested.await(5, TimeUnit.SECONDS));
        var now = Instant.now();
        TestLeaseFixture.grant(manager, "specbot00", id("specbot00"), now.plusSeconds(60), now);
        release.countDown();
        assertEquals(29, pending.toCompletableFuture().get(5, TimeUnit.SECONDS));
        assertEquals(28, manager.status().webLeases());
        assertEquals(0, manager.status().transientTeams());
        assertTrue(manager.hasUsableReconnectLease("specbot00", id("specbot00")));
    }

    private int register() throws Exception {
        return manager.registerWebLeases().toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    private static UUID id(String username) {
        return UUID.nameUUIDFromBytes(username.getBytes(StandardCharsets.UTF_8));
    }

    private void issue(HttpExchange exchange) throws IOException {
        try (exchange) {
            var body =
                    JsonParser.parseString(
                                    new String(
                                            exchange.getRequestBody().readAllBytes(),
                                            StandardCharsets.UTF_8))
                            .getAsJsonObject();
            var names = new Gson().fromJson(body.get("usernames"), String[].class);
            receivedKeyId = exchange.getRequestHeaders().getFirst("X-CC-Key-Id");
            receivedServerId = body.get("serverId").getAsString();
            requests.add(List.of(names));
            requested.countDown();
            try {
                if (!release.await(6, TimeUnit.SECONDS)) throw new IOException("test stalled");
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IOException(failure);
            }
            var bots = new ArrayList<Map<String, String>>();
            for (var name : names) {
                String signed = mismatch && name.equals("autobot63") ? "autobot62" : name;
                var token =
                        TestLeaseToken.sign(
                                new TestLeaseToken.Claims(
                                        receivedServerId,
                                        UUID.fromString(body.get("sessionId").getAsString()),
                                        body.get("generation").getAsLong(),
                                        signed,
                                        id(signed),
                                        Instant.now().plusSeconds(600).getEpochSecond(),
                                        UUID.randomUUID().toString()),
                                leaseSecret);
                bots.add(Map.of("username", name, "leaseToken", token));
            }
            byte[] response =
                    new Gson().toJson(Map.of("bots", bots)).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
        }
    }
}

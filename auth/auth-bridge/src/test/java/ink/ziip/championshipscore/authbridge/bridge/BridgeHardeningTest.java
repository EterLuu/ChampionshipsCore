package ink.ziip.championshipscore.authbridge.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import fr.xephi.authme.data.auth.PlayerAuth;
import fr.xephi.authme.datasource.DataSource;

import ink.ziip.championshipscore.auth.AuthAdmissionOwner;
import ink.ziip.championshipscore.auth.AuthSyncLoop.Outcome;
import ink.ziip.championshipscore.auth.BanPresentation;
import ink.ziip.championshipscore.authbridge.authme.AuthMeHashStore;
import ink.ziip.championshipscore.authbridge.model.BridgeChange;
import ink.ziip.championshipscore.authbridge.model.BridgeControlJob;
import ink.ziip.championshipscore.authbridge.model.BridgeControlJobEnvelope;
import ink.ziip.championshipscore.authbridge.model.BridgeControlPlayer;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

class BridgeHardeningTest {
    private static final String HASH = "$2b$12$" + "a".repeat(53);
    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir Path dir;
    private HttpServer server;
    private BridgeApiClient client;
    private BridgeUuidResolver resolver;
    private LocalAccessState state;
    private BridgeSynchronizer sync;
    private final Map<String, PlayerAuth> rows = new HashMap<>();
    private final List<Player> online = new ArrayList<>();
    private final List<String> kicked = new ArrayList<>();
    private final List<String> completions = new CopyOnWriteArrayList<>();
    private volatile String control = "{}";
    private volatile String changes = "{\"changes\":[],\"nextCursor\":\"1\"}";
    private boolean blockStaging;
    private int lookups;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/internal/bridge/",
                exchange -> {
                    String path = exchange.getRequestURI().getPath();
                    String body = "{}";
                    if (path.endsWith("/control-job")) body = control;
                    if (path.endsWith("/changes")) body = changes;
                    if (path.endsWith("/complete")) {
                        completions.add(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        control = "{}";
                    }
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                });
        server.start();
        client =
                new BridgeApiClient(
                        "http://127.0.0.1:" + server.getAddress().getPort(),
                        "bridge",
                        "x".repeat(32),
                        false,
                        TIMEOUT,
                        TIMEOUT);
        resolver = new BridgeUuidResolver(TIMEOUT, TIMEOUT);
        state = new LocalAccessState(dir.resolve("state.yml").toFile());
        state.markBindingSnapshotApplied();
        sync =
                new BridgeSynchronizer(
                        plugin(),
                        client,
                        store(),
                        state,
                        "renamed",
                        "revoked",
                        resolver,
                        AuthAdmissionOwner.BRIDGE,
                        new BanPresentation("banned", "", "", "raw", "UTC"));
    }

    @AfterEach
    void close() {
        server.stop(0);
        client.close();
        resolver.close();
    }

    @Test
    void approvalHoldsMaintenanceAndFailedStagingRetriesOnlyTheSuccess() throws Exception {
        String job = UUID.randomUUID().toString();
        control =
                JSON.writeValueAsString(
                        new BridgeControlJobEnvelope(
                                new BridgeControlJob(
                                        job,
                                        "AUTHME_IMPORT_MISSING",
                                        List.of(player("User", job)))));
        UUID pending = UUID.randomUUID();
        assertTrue(state.approveLogin(pending));
        assertEquals(Outcome.PAUSED, sync.syncOnce(Duration.ZERO));
        assertFalse(state.approveLogin(UUID.randomUUID()));
        assertEquals(0, lookups);
        state.finishLogin(pending);

        blockStaging = true;
        assertEquals(Outcome.FAILED, sync.syncOnce(Duration.ZERO));
        assertTrue(rows.containsKey("user"));
        assertTrue(state.maintenanceInProgress());
        assertNull(state.pendingControlCompletion());
        assertNull(
                new LocalAccessState(dir.resolve("state.yml").toFile()).pendingControlCompletion());
        assertTrue(completions.isEmpty());
        assertEquals(Outcome.FAILED, sync.syncOnce(Duration.ZERO));
        assertTrue(completions.isEmpty());

        Files.delete(dir.resolve("state.yml.tmp"));
        assertEquals(Outcome.CAUGHT_UP, sync.syncOnce(Duration.ZERO));
        assertEquals(1, lookups);
        assertEquals(1, completions.size());
        var completion = JSON.readTree(completions.getFirst());
        assertTrue(completion.path("success").asBoolean());
        assertEquals(1, completion.path("result").path("imported").asInt());
        assertFalse(state.maintenanceInProgress());
    }

    @Test
    void replayReconcilesFinalBansRevocationsAndMismatchesOnly() throws Exception {
        String account = UUID.randomUUID().toString();
        for (var name : List.of("Blocked", "Removed", "Mismatch", "Allowed")) {
            UUID id = UUID.randomUUID();
            state.recordIdentity(name, account, id.toString());
            online.add(onlinePlayer(name, name.equals("Mismatch") ? UUID.randomUUID() : id));
        }
        state.beginResynchronization();
        state.markBindingSnapshotApplied();
        changes =
                """
                {"changes":[
                {"id":"1","operation":"BANNED","accountId":"%1$s","authmeUsername":"Blocked"},
                {"id":"2","operation":"REVOKED","accountId":"%1$s","authmeUsername":"Removed"},
                {"id":"3","operation":"BANNED","accountId":"%1$s","authmeUsername":"Allowed"},
                {"id":"4","operation":"UNBANNED","accountId":"%1$s","authmeUsername":"Allowed"}
                ],"nextCursor":"4"}
                """
                        .formatted(account);
        assertEquals(Outcome.CAUGHT_UP, sync.syncOnce(Duration.ZERO));
        assertFalse(state.resynchronizing());
        assertEquals(List.of("Blocked", "Removed", "Mismatch"), kicked);
    }

    @Test
    void provisionRestoresMissingRowAndReusedNameAcceptsLowerVersion() {
        String first = UUID.randomUUID().toString();
        state.recordIdentity("User", first);
        state.setAuthVersion("User", 9);
        sync.apply(provision(first, 9));
        assertNotNull(rows.remove("user"));
        String second = UUID.randomUUID().toString();
        sync.apply(provision(second, 1));
        assertEquals(UUID.fromString(second), rows.get("user").getUuid());
        assertEquals(1, state.authVersion("User", second));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"AUTHME_IMPORT_MISSING", "AUTHME_REMOVE_UNKNOWN", "IDENTITY_MODE_MIGRATION"})
    void duplicateAccountSpellingsAreRejectedBeforeAnyMutation(String operation) {
        String account = UUID.randomUUID().toString();
        var players = List.of(player("First", account), player("Second", account.replace("-", "")));
        var job = new BridgeControlJob(account, operation, players);
        var operations = new BridgeControlOperations(store(), state, resolver);
        var failure = assertThrows(IllegalArgumentException.class, () -> operations.execute(job));
        assertTrue(failure.getMessage().contains("Duplicate accountId"));
        assertEquals(0, lookups);
    }

    private static BridgeChange provision(String account, int version) {
        return new BridgeChange(
                "1",
                account,
                "PROVISION",
                version,
                "User",
                null,
                "UUID",
                account,
                HASH,
                null,
                null,
                false,
                List.of());
    }

    private static BridgeControlPlayer player(String name, String account) {
        return new BridgeControlPlayer(
                account,
                name,
                HASH,
                "OFFLINE",
                null,
                UUID.randomUUID().toString(),
                UUID.randomUUID().toString());
    }

    private AuthMeHashStore store() {
        DataSource source =
                mock(
                        DataSource.class,
                        (proxy, method, args) ->
                                switch (method.getName()) {
                                    case "isAuthAvailable" -> {
                                        lookups++;
                                        yield rows.containsKey(args[0]);
                                    }
                                    case "saveAuth" -> {
                                        var row = (PlayerAuth) args[0];
                                        rows.put(row.getNickname(), row);
                                        if (blockStaging)
                                            Files.createDirectory(dir.resolve("state.yml.tmp"));
                                        yield true;
                                    }
                                    case "invalidateCache" -> null;
                                    default -> throw new AssertionError(method);
                                });
        return new AuthMeHashStore(source, dir.resolve("replacement.json"));
    }

    private Player onlinePlayer(String name, UUID uuid) {
        return mock(
                Player.class,
                (proxy, method, args) ->
                        switch (method.getName()) {
                            case "getName" -> name;
                            case "getUniqueId" -> uuid;
                            case "kick" -> {
                                assertFalse(state.resynchronizing());
                                kicked.add(name);
                                yield null;
                            }
                            default -> throw new AssertionError(method);
                        });
    }

    private Plugin plugin() {
        var scheduler =
                mock(
                        BukkitScheduler.class,
                        (proxy, method, args) ->
                                switch (method.getName()) {
                                    case "callSyncMethod" ->
                                            CompletableFuture.completedFuture(
                                                    ((Callable<?>) args[1]).call());
                                    case "runTask" -> {
                                        ((Runnable) args[1]).run();
                                        yield null;
                                    }
                                    default -> throw new AssertionError(method);
                                });
        var bukkit =
                mock(
                        Server.class,
                        (proxy, method, args) ->
                                switch (method.getName()) {
                                    case "getOnlinePlayers" -> online;
                                    case "getScheduler" -> scheduler;
                                    default -> throw new AssertionError(method);
                                });
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        return mock(
                Plugin.class,
                (proxy, method, args) ->
                        switch (method.getName()) {
                            case "getLogger" -> logger;
                            case "getServer" -> bukkit;
                            default -> throw new AssertionError(method);
                        });
    }

    private static <T> T mock(Class<T> type, InvocationHandler handler) {
        return type.cast(
                Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}

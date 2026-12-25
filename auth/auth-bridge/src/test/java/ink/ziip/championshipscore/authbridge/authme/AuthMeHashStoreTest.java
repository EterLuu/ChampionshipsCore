package ink.ziip.championshipscore.authbridge.authme;

import static org.junit.jupiter.api.Assertions.*;

import fr.xephi.authme.data.auth.PlayerAuth;
import fr.xephi.authme.datasource.DataSource;
import fr.xephi.authme.security.crypts.HashedPassword;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class AuthMeHashStoreTest {
    private static final String HASH = "$2b$12$" + "a".repeat(53);
    private static final String NEXT = "$2a$12$" + "b".repeat(53);
    private final UUID id = UUID.randomUUID();
    private final Map<String, PlayerAuth> rows = new HashMap<>();
    private boolean interruptSave;
    private final DataSource data =
            (DataSource)
                    Proxy.newProxyInstance(
                            DataSource.class.getClassLoader(),
                            new Class<?>[] {DataSource.class},
                            (proxy, method, args) ->
                                    switch (method.getName()) {
                                        case "getAuth" -> rows.get(args[0]);
                                        case "isAuthAvailable" -> rows.containsKey(args[0]);
                                        case "getAllAuths" -> List.copyOf(rows.values());
                                        case "saveAuth" -> {
                                            if (interruptSave) throw new SimulatedCrash();
                                            PlayerAuth row = (PlayerAuth) args[0];
                                            yield rows.putIfAbsent(row.getNickname(), row) == null;
                                        }
                                        case "updatePassword" -> {
                                            rows.get(args[0]).setPassword((HashedPassword) args[1]);
                                            yield true;
                                        }
                                        case "updateRealName" -> {
                                            rows.get(args[0]).setRealName((String) args[1]);
                                            yield true;
                                        }
                                        case "removeAuth" -> rows.remove(args[0]) != null;
                                        case "invalidateCache" -> null;
                                        default -> throw new AssertionError(method);
                                    });
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory;
    private AuthMeHashStore store;

    @org.junit.jupiter.api.BeforeEach
    void openStore() {
        store = new AuthMeHashStore(data, directory.resolve("replacement.json"));
    }

    private static final class SimulatedCrash extends Error {}

    @Test
    void interruptedReplacementRestoresOriginalRowBeforeMigrationRetry() {
        store.provision("User", HASH, id);
        var target = UUID.randomUUID();
        var migration = List.of(new AuthMeHashStore.UuidMigration("User", id, target));
        interruptSave = true;
        assertThrows(SimulatedCrash.class, () -> store.migrateUuids(migration));
        assertTrue(rows.isEmpty());
        assertTrue(java.nio.file.Files.exists(directory.resolve("replacement.json")));

        interruptSave = false;
        openStore();
        assertEquals(id, rows.get("user").getUuid());
        assertEquals(HASH, rows.get("user").getPassword().getHash());
        assertEquals(new AuthMeHashStore.ReconcileResult(1, 1, 0), store.migrateUuids(migration));
        assertEquals(target, rows.get("user").getUuid());
        assertEquals(HASH, rows.get("user").getPassword().getHash());
        assertFalse(java.nio.file.Files.exists(directory.resolve("replacement.json")));
    }

    @Test
    void provisionsUpdatesRenamesAndRemovesIdempotently() {
        assertThrows(NullPointerException.class, () -> new AuthMeHashStore(null));
        assertThrows(
                IllegalArgumentException.class, () -> store.provision("User", "plaintext", id));
        assertThrows(IllegalStateException.class, () -> store.updatePassword("User", HASH));
        store.provision("User", HASH, id);
        store.provision("User", NEXT, id);
        assertEquals(NEXT, rows.get("user").getPassword().getHash());
        store.updatePassword("USER", HASH);
        store.rename("User", "Renamed", id);
        store.rename("User", "Renamed", id);
        assertEquals(Set.of("renamed"), rows.keySet());
        assertEquals(HASH, rows.get("renamed").getPassword().getHash());
        assertEquals(id, rows.get("renamed").getUuid());
        store.remove("Renamed");
        store.remove("Renamed");
        assertTrue(rows.isEmpty());
    }

    @Test
    void reconcilesOnlyMissingUnknownAndMatchingIdentities() {
        UUID next = UUID.randomUUID();
        store.provision("User", HASH, id);
        var accounts =
                List.of(
                        new AuthMeHashStore.ProvisionAccount("user", NEXT, next),
                        new AuthMeHashStore.ProvisionAccount("Other", NEXT, next));
        assertEquals(1, store.importMissing(accounts).changed());
        assertEquals(0, store.importMissing(accounts).changed());
        assertEquals(1, store.removeUnknown(Set.of("USER")).changed());
        assertEquals(Set.of("user"), rows.keySet());
        var migrations =
                List.of(
                        new AuthMeHashStore.UuidMigration("user", id, next),
                        new AuthMeHashStore.UuidMigration("Missing", id, next));
        assertEquals(new AuthMeHashStore.ReconcileResult(2, 1, 1), store.migrateUuids(migrations));
        assertEquals(0, store.migrateUuids(migrations).changed());
        assertEquals(next, rows.get("user").getUuid());
        assertEquals(HASH, rows.get("user").getPassword().getHash());
        assertThrows(
                IllegalStateException.class,
                () ->
                        store.migrateUuids(
                                List.of(
                                        new AuthMeHashStore.UuidMigration(
                                                "user", id, UUID.randomUUID()))));
    }

    @Test
    void discoversPublicMethodsThenPreferredInheritedFieldsThenPluginDatabase() {
        DataSource other = new AuthMeHashStoreTest().data;
        class Base {
            private final DataSource dataSource = data;
        }
        class Api extends Base {
            private final DataSource alternative = other;
        }
        class Plugin {
            private final DataSource database = other;
        }
        class Getter {
            public DataSource storage() {
                return other;
            }
        }
        assertSame(other, AuthMeHashStore.resolveDataSource(new Getter(), null));
        assertSame(other, AuthMeHashStore.resolveDataSource(new Api(), new Getter()));
        assertSame(data, AuthMeHashStore.resolveDataSource(new Api(), new Plugin()));
        assertSame(other, AuthMeHashStore.resolveDataSource(new Object(), new Plugin()));
        assertThrows(
                IllegalStateException.class,
                () -> AuthMeHashStore.resolveDataSource(new Object(), null));
    }
}

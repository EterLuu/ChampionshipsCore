package ink.ziip.championshipscore.core.event;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.finale.FinaleOutcome;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

class EventStateStoreTest {
    private static final List<GameTypeEnum> POOL =
            List.of(
                    GameTypeEnum.Bingo,
                    GameTypeEnum.ParkourTag,
                    GameTypeEnum.BattleBox,
                    GameTypeEnum.TNTRun,
                    GameTypeEnum.SkyWars,
                    GameTypeEnum.TGTTOS,
                    GameTypeEnum.AceRace,
                    GameTypeEnum.LaserBox);

    @TempDir Path directory;

    @Test
    void activeEventAllowsOnlyItsConfiguredGames() {
        EventStateStore.ActiveEvent event =
                new EventStateStore.ActiveEvent(
                        "id",
                        "s4cc",
                        "赛事",
                        false,
                        List.of(
                                new EventStateStore.EventGame(GameTypeEnum.Bingo, "default", "宾果"),
                                new EventStateStore.EventGame(
                                        GameTypeEnum.BuildMart, "default", "建造市场")),
                        List.of(1D, 1.5D));

        assertTrue(event.allows(GameTypeEnum.Bingo));
        assertTrue(event.allows(GameTypeEnum.BuildMart));
        assertFalse(event.allows(GameTypeEnum.TGTTOS));
    }

    @Test
    void loadsAPoolWithFewerRoundsThanGamesAndOneFinale() throws Exception {
        EventStateStore store = store();
        store.save(
                event(Stream.concat(POOL.stream(), Stream.of(GameTypeEnum.Dodgebolt)).toList(), 6));

        EventStateStore.ActiveEvent loaded = store.load();
        assertNotNull(loaded);
        assertEquals(9, loaded.games().size());
        assertEquals(6, loaded.roundMultipliers().size());
    }

    @Test
    void rejectsMoreRoundsThanScoringGamesOrSeveralFinales() throws Exception {
        EventStateStore store = store();
        store.save(event(POOL.subList(0, 5), 6));
        assertNull(store.load());
        store.save(event(List.of(GameTypeEnum.Bingo), 0));
        assertNull(store.load());
        store.save(
                event(
                        List.of(
                                GameTypeEnum.Bingo,
                                GameTypeEnum.Dodgebolt,
                                GameTypeEnum.SulfurSoccer),
                        1));
        assertNull(store.load());
    }

    private EventStateStore store() throws Exception {
        TestPlugin plugin = allocate(TestPlugin.class);
        set(plugin, "dataFolder", directory.toFile());
        return new EventStateStore(plugin);
    }

    private static EventTeamImport.Event event(List<GameTypeEnum> games, int rounds) {
        return new EventTeamImport.Event(
                UUID.randomUUID().toString(),
                "s4cc",
                "赛事",
                "READY",
                games.stream()
                        .map(game -> new EventTeamImport.Game(game.name(), "s4cc", game.name()))
                        .toList(),
                Collections.nCopies(rounds, 1D));
    }

    @Test
    void databasePreservesSameEventAndRejectsStaleWritesAndUndoes() throws Exception {
        var plugin = mock(RuntimePlugin.class);
        var database = mock(DatabaseManager.class);
        when(plugin.paths()).thenReturn(PluginPaths.of(directory));
        when(plugin.getDatabaseManager()).thenReturn(database);
        when(database.isInitialized()).thenReturn(true);
        String url = "jdbc:sqlite:" + directory.resolve("events.db");
        when(database.getConnection()).thenAnswer(i -> java.sql.DriverManager.getConnection(url));
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            var schema =
                    new String(
                            getClass()
                                    .getResourceAsStream("/database/schema-sqlite.sql")
                                    .readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8);
            int start = schema.indexOf("CREATE TABLE IF NOT EXISTS cc_active_event");
            statement.execute(schema.substring(start, schema.indexOf(';', start)));
        }
        var writes = new java.util.ArrayDeque<Runnable>();
        when(database.execute(any()))
                .thenAnswer(
                        i -> {
                            writes.add(i.getArgument(0));
                            return java.util.concurrent.CompletableFuture.completedFuture(null);
                        });
        var store = new EventStateStore(plugin);
        var event = event(List.of(GameTypeEnum.Bingo, GameTypeEnum.Dodgebolt), 1);
        store.save(event);
        var played = new FinaleOutcome(GameTypeEnum.Dodgebolt, "Red", FinaleResolution.PLAYED, 42);
        var forced =
                new FinaleOutcome(GameTypeEnum.Dodgebolt, "Blue", FinaleResolution.FORCE_WIN, 43);
        store.recordFinale(event.id(), played);
        store.recordFinale(event.id(), forced);
        store.reloadFromDatabase();
        assertEquals(forced, store.load().finale());
        writes.removeLast().run();
        writes.removeFirst().run();
        var restart = new EventStateStore(plugin);
        restart.save(event);
        assertEquals(forced, new EventStateStore(plugin).load().finale());
        restart.clearFinale(GameTypeEnum.Bingo);
        assertEquals(forced, restart.load().finale());
        restart.clearFinale(GameTypeEnum.Dodgebolt);
        writes.remove().run();
        assertNull(new EventStateStore(plugin).load().finale());
        restart.recordFinale(event.id(), played);
        writes.remove().run();
        assertEquals(played, new EventStateStore(plugin).load().finale());
        restart.recordFinale(event.id(), forced);
        restart.save(event(POOL, 1));
        writes.remove().run();
        restart.recordFinale(event.id(), forced);
        assertTrue(writes.isEmpty());
        assertNull(new EventStateStore(plugin).load().finale());
    }

    @Test
    void legacyStorePreservesDecisionThroughArchiveAndReimport() throws Exception {
        var imported = event(POOL, 1);
        var outcome =
                new FinaleOutcome(GameTypeEnum.Dodgebolt, "Red", FinaleResolution.FORCE_WIN, 1);
        store().save(imported);
        store().recordFinale(imported.id(), outcome);
        store().save(imported);
        assertTrue(store().markArchived());
        assertEquals(outcome, store().load().finale());
        store().save(event(POOL, 1));
        assertNull(store().load().finale());
    }
}

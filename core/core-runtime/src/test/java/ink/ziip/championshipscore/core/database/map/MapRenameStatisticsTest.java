package ink.ziip.championshipscore.core.database.map;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.daily.entry.DailyMapStatEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchAward;
import ink.ziip.championshipscore.core.daily.entry.DailyMatchResultEntry;
import ink.ziip.championshipscore.core.daily.entry.DailyPkwRecordEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyPkwRecordType;
import ink.ziip.championshipscore.core.daily.stats.LaserShowdownStats;
import ink.ziip.championshipscore.core.database.ConnectionSource;
import ink.ziip.championshipscore.core.database.daily.DailyStatsDaoImpl;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore.DraftOrigin;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

class MapRenameStatisticsTest {
    private static final GameTypeEnum GAME = GameTypeEnum.ParkourWarrior;
    private final UUID player = UUID.randomUUID();

    @Test
    void mergesInactiveDestinationOnceAndKeepsSourceIdOnlyAfterCommit(@TempDir Path directory)
            throws Exception {
        ConnectionSource source =
                () -> DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("rename.db"));
        try (var connection = source.open();
                var sql = connection.createStatement();
                var schema = getClass().getResourceAsStream("/database/schema-sqlite.sql")) {
            assertNotNull(schema);
            for (String statement :
                    new String(schema.readAllBytes(), StandardCharsets.UTF_8).split(";"))
                if (!statement.isBlank()) sql.execute(statement);
        }
        var registry = new MapRegistryDao(source);
        long id = registry.ensureRegistered(GAME, "old", "Original");
        var dao = new DailyStatsDaoImpl(source, Logger.getAnonymousLogger());
        var batch = List.of(award("old", 6, 400), award("old", 8, 300), award("new", 8, 360));
        assertEquals(batch, dao.saveMatch(batch));
        assertEquals(List.of(), dao.saveMatch(batch));
        assertNotEquals(id, registry.ensureRegistered(GAME, "new", "Retired"));

        var templates = new MapTemplateStore(directory);
        var oldId = new MapTemplateId(GAME, "old");
        var newId = new MapTemplateId(GAME, "new");
        templates.saveDraft(
                oldId,
                Files.createDirectory(directory.resolve("source")),
                null,
                null,
                0,
                DraftOrigin.HUMAN);
        assertTrue(templates.renameTemplate(oldId, newId));
        try (var transaction = new MapRecordRenameTransaction(source.open())) {
            transaction.migrate(GAME, "old", "new", "Original", "New name");
        }
        assertTrue(templates.renameTemplate(newId, oldId));
        assertTrue(templates.hasDraft(oldId));
        assertEquals(2, dao.getPlayerMapStats().size());
        assertEquals(id, registry.ensureRegistered(GAME, "old", "Original"));
        assertTrue(templates.renameTemplate(oldId, newId));
        try (var transaction = new MapRecordRenameTransaction(source.open())) {
            transaction.migrate(GAME, "old", "new", "Original", "New name");
            transaction.commit();
        }
        assertEquals(id, registry.ensureRegistered(GAME, "new", "New name"));
        assertTrue(templates.hasDraft(newId));
        assertFalse(templates.hasDraft(oldId));
        var rows = dao.getPlayerMapStats();
        assertEquals(1, rows.size());
        var row = rows.getFirst();
        assertEquals("new", row.map());
        assertEquals(3L, row.gamesPlayed());
        assertEquals(3L, row.laser().games());
        assertEquals(8L, row.maxStars());
        assertEquals(Map.of("coins", 22L, "trials", 3L), row.metrics());
        assertThrows(UnsupportedOperationException.class, () -> row.metrics().clear());
        assertEquals(300L, dao.getPlayerPkwRecords().getFirst().durationMs());
        assertEquals(3L, dao.getMatchResultMapAggregates().getFirst().wins());
    }

    private DailyMatchAward award(String map, long stars, long duration) {
        UUID match = UUID.randomUUID();
        var result =
                new DailyMatchResultEntry(
                        match, player, "Runner", GAME, map, "blue", 1, true, 0, 0, duration);
        var delta =
                new DailyMapStatEntry(
                        player,
                        "Runner",
                        GAME,
                        map,
                        1,
                        1,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        stars,
                        1,
                        duration,
                        new LaserShowdownStats(1, 0, 0, 0, 0, 0, 0, 0, 0),
                        Map.of("coins", stars, "trials", 1L));
        var record =
                new DailyPkwRecordEntry(
                        player,
                        "Runner",
                        map,
                        DailyPkwRecordType.STARS_TIME,
                        stars,
                        duration,
                        match,
                        duration);
        return new DailyMatchAward(result, delta, List.of(record));
    }
}

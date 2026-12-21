package ink.ziip.championshipscore.core.database.world;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.spi.game.world.RemoteWorldReservation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLNonTransientException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class RemoteWorldStoreRouteTest {
    @Test
    void manifestFencesRecoveryAndOrderedInboxToTheOwningSlot(@TempDir Path directory)
            throws Exception {
        String uri = "jdbc:sqlite:" + directory.resolve("matches.db");
        try (var db = DriverManager.getConnection(uri);
                var statements = db.createStatement();
                var schema = getClass().getResourceAsStream("/database/schema-sqlite.sql")) {
            assertNotNull(schema);
            for (var sql : new String(schema.readAllBytes(), StandardCharsets.UTF_8).split(";")) {
                if (sql.contains("remote_bingo_")) statements.execute(sql);
            }
        }
        var runner = UUID.randomUUID();
        var hunter = UUID.randomUUID();
        var manifest =
                new MatchManifest(
                        ProtocolVersion.CURRENT,
                        UUID.randomUUID(),
                        1,
                        1,
                        "world-1",
                        MatchRunMode.DAILY,
                        0,
                        "settings",
                        new MineHuntManifestPayload(30, Set.of(runner), Map.of()),
                        WorldBorderSpec.defaults(GameType.MINEHUNT),
                        List.of(
                                new TeamSnapshot(1, "Red", "RED", "#ff0000", List.of(runner)),
                                new TeamSnapshot(2, "Blue", "BLUE", "#0000ff", List.of(hunter))),
                        List.of(
                                new PlayerSnapshot(runner, "runner", ParticipantRole.PLAYER, 1),
                                new PlayerSnapshot(hunter, "hunter", ParticipantRole.PLAYER, 2)),
                        null);
        var store = new RemoteWorldStore(() -> DriverManager.getConnection(uri), () -> "test");
        store.create(manifest);
        var expected = RemoteWorldReservation.from(manifest);
        assertEquals("minehunt", expected.slotId());
        assertEquals(List.of(expected), store.outstandingMatches());
        var ready =
                MatchMessages.event(
                        manifest.matchId(),
                        1,
                        1,
                        MatchEventType.READY,
                        Map.of(),
                        Clock.systemUTC());
        assertThrows(
                SQLNonTransientException.class,
                () -> store.recordProcessed(ready, MatchState.READY));
        assertTrue(store.recordProcessed(ready.withSlot("minehunt"), MatchState.READY));
        assertFalse(store.recordProcessed(ready.withSlot("minehunt"), MatchState.READY));
        var released =
                MatchMessages.event(
                        manifest.matchId(),
                        1,
                        3,
                        MatchEventType.RELEASED,
                        Map.of("worlds", "reset"),
                        Clock.systemUTC());
        assertFalse(store.reconcileRelease(released));
        assertEquals(List.of(expected), store.outstandingMatches());
        assertTrue(store.reconcileRelease(released.withSlot("minehunt")));
        assertTrue(store.outstandingMatches().isEmpty());
    }
}

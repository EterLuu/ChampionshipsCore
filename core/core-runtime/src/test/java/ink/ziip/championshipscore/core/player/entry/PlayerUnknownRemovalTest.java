package ink.ziip.championshipscore.core.player.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ink.ziip.championshipscore.spi.player.entry.PlayerUnknownRemovalResult;
import ink.ziip.championshipscore.spi.player.event.PlayerUnknownRemovalEvent;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

class PlayerUnknownRemovalTest {
    @Test
    void copiesAllowlistAndDoesNotTrackLaterMutation() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        Set<UUID> allowed = new TreeSet<>(Set.of(first, second));

        PlayerUnknownRemovalEvent event = new PlayerUnknownRemovalEvent(allowed);
        allowed.clear();

        assertEquals(Set.of(first, second), event.getAllowedUuids());
        assertFalse(event.completion().isDone());
    }

    @Test
    void copiesResultCollectionsAndSumsRows() {
        UUID removed = UUID.randomUUID();
        Set<UUID> removedUuids = new java.util.HashSet<>(Set.of(removed));
        Map<String, Integer> rows = new LinkedHashMap<>(Map.of("players", 1, "player_points", 3));

        PlayerUnknownRemovalResult result = new PlayerUnknownRemovalResult(3, removedUuids, rows);
        removedUuids.clear();
        rows.clear();

        assertEquals(Set.of(removed), result.removedUuids());
        assertEquals(4, result.removedRows());
        assertEquals(1, result.removedRowsByTable().get("players"));
        assertThrows(
                UnsupportedOperationException.class,
                () -> result.removedRowsByTable().put("teams", 1));
    }

    @Test
    void rejectsInvalidTableNames() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put(null, 1);
        assertThrows(
                IllegalArgumentException.class,
                () -> new PlayerUnknownRemovalResult(1, Set.of(), rows));
    }
}

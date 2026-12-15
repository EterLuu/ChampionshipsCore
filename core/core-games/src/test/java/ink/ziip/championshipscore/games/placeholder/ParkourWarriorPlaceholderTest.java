package ink.ziip.championshipscore.games.placeholder;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourTally;
import ink.ziip.championshipscore.games.parkourwarrior.runtime.ParkourWarriorSession;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class ParkourWarriorPlaceholderTest {
    private static class Area extends ParkourWarriorSession {
        private Area() {
            super(null);
        }

        @Override
        public ParkourTally getPlayerProgress(UUID id) {
            return new ParkourTally(11, 4, 3, 2, 1, Map.of("gate", 3));
        }
    }

    @Test
    void branchLookupKeepsRepeatedSuffixesInTheMapNameAndAllMetricKeys() throws Exception {
        ArenaSlot<ParkourWarriorConfig> area = allocate(ArenaSlot.class);
        set(area, "activeSession", allocate(Area.class));
        var expansion =
                new ParkourWarriorPlaceholder(null) {
                    @Override
                    protected ArenaSlot<ParkourWarriorConfig> resolveAreaByName(
                            String map, OfflinePlayer player) {
                        return "test_gate".equals(map) ? area : null;
                    }
                };
        UUID id = UUID.randomUUID();
        Player player =
                proxy(
                        Player.class,
                        (p, m, args) ->
                                switch (m.getName()) {
                                    case "getPlayer" -> p;
                                    case "getUniqueId" -> id;
                                    default -> throw new AssertionError(m.getName());
                                });
        assertEquals(
                "3", expansion.onRequest(player, "player_progress_sub_checkpoint_test_gate_gate"));
        assertEquals(
                ScoreMessages.PLACEHOLDER_NONE,
                expansion.onRequest(player, "player_progress_sub_checkpoint_"));
        assertEquals(
                ScoreMessages.PLACEHOLDER_NONE,
                expansion.onRequest(null, "player_main_checkpoints_test_gate"));
        Map.of("main", 11, "3rd", 3, "4th", 2, "5th", 1, "total_main", 4)
                .forEach(
                        (key, value) ->
                                assertEquals(
                                        value.toString(),
                                        expansion.onRequest(
                                                player,
                                                "player_" + key + "_checkpoints_test_gate")));
    }
}

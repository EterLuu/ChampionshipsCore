package ink.ziip.championshipscore.games.placeholder;

import static ink.ziip.championshipscore.games.lasershowdown.presentation.LaserShowdownExpansion.rankRow;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.core.config.message.ScoreMessages;

import org.junit.jupiter.api.Test;

import java.util.List;

class LaserShowdownPlaceholderTest {
    @Test
    void rowsShowEveryAvailableTeamIncludingTheOddLastOne() {
        assertEquals(ScoreMessages.PLACEHOLDER_NONE, rankRow(List.of(), 0));
        assertEquals("a", rankRow(List.of("a"), 0));
        assertEquals(ScoreMessages.PLACEHOLDER_NONE, rankRow(List.of("a", "b"), 1));
        assertEquals("a | b", rankRow(List.of("a", "b", "c"), 0));
        assertEquals("c", rankRow(List.of("a", "b", "c"), 1));
        assertEquals("c | d", rankRow(List.of("a", "b", "c", "d"), 1));
    }
}

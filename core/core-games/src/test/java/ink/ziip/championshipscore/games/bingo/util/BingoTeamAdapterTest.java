package ink.ziip.championshipscore.games.bingo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

class BingoTeamAdapterTest {
    @Test
    void cooperativeRemaindersUseCanonicalUuidOrder() {
        var first = new java.util.UUID(0, 1);
        var last = new java.util.UUID(0, 2);
        var team =
                new ChampionshipTeam(
                        1,
                        "red",
                        "red",
                        "#ff0000",
                        new java.util.LinkedHashSet<>(List.of(last, first)),
                        null) {};
        assertEquals(List.of(first, last), BingoTeamAdapter.canonicalMembers(team));
    }

    @Test
    void dailyTeamsUseTheirFrozenOrderForScoring() {
        var red = new ChampionshipTeam(-11, "red", "red", "#ff0000", Set.of(), null) {};
        var blue = new ChampionshipTeam(-12, "blue", "blue", "#0000ff", Set.of(), null) {};
        assertEquals(Map.of(0, red, 1, blue), BingoTeamAdapter.byScoringId(List.of(red, blue)));
    }
}

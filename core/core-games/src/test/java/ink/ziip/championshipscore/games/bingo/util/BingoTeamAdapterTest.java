package ink.ziip.championshipscore.games.bingo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

class BingoTeamAdapterTest {
    @Test
    void dailyTeamsUseTheirFrozenOrderForScoring() {
        var red = new ChampionshipTeam(-11, "red", "red", "#ff0000", Set.of(), null) {};
        var blue = new ChampionshipTeam(-12, "blue", "blue", "#0000ff", Set.of(), null) {};
        assertEquals(Map.of(0, red, 1, blue), BingoTeamAdapter.byScoringId(List.of(red, blue)));
    }
}

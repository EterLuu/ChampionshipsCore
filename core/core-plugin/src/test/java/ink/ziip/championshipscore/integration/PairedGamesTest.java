package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.core.schedule.PairedScheduleFixture;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.games.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.games.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;

import java.util.*;

class PairedGamesTest {
    @Test
    void realAreasFeedTheSameWinAndDrawRules() throws Exception {
        var teams = List.<ChampionshipTeam>of(new TestTeam(1), new TestTeam(2));
        for (var entry :
                Map.<GameTypeEnum, Class<? extends BasePairedGameInstance>>of(
                                GameTypeEnum.BattleBox,
                                BattleBoxArea.class,
                                GameTypeEnum.LaserBox,
                                LaserBoxArea.class,
                                GameTypeEnum.ParkourTag,
                                ParkourTagArea.class)
                        .entrySet()) {
            assertEquals(
                    Map.of(teams.getFirst(), 1.5, teams.getLast(), 0.5),
                    PairedScheduleFixture.recordDrawAndWin(
                            allocate(ChampionshipsCore.class),
                            entry.getKey(),
                            allocate(entry.getValue()),
                            teams));
        }
    }

    private static final class TestTeam extends ChampionshipTeam {
        TestTeam(int id) {
            super(id, "team-" + id, "red", "#FFFFFF", null);
        }
    }
}

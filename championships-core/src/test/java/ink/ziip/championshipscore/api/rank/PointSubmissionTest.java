package ink.ziip.championshipscore.api.rank;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.GameExecutionContext;
import ink.ziip.championshipscore.api.player.PlayerManager;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

class PointSubmissionTest {
    @Test
    void launchesShareTheRegisteredScoreEntryAndTestsKeepTheirOwnDomain() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var player = UUID.randomUUID();
        set(plugin, "playerManager", allocate(Names.class));
        var teams = allocate(TeamManager.class);
        var formal = new ChampionshipTeam(1, "red", "red", "", Set.of(player), null) {};
        var test = new ChampionshipTeam(2, "blue", "blue", "", Set.of(player), null) {};
        set(teams, "cachedTeams", new ConcurrentHashMap<>(Map.of("red", formal)));
        set(teams, "transientTeamByPlayer", new ConcurrentHashMap<>(Map.of(player, test)));
        set(plugin, "teamManager", teams);
        var rows =
                List.of(
                        new PointSubmission(
                                UUID.randomUUID(),
                                player,
                                null,
                                GameTypeEnum.LaserBox,
                                "arena",
                                "1",
                                12));
        UUID scoring = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            var context = GameExecutionContext.formalRun(UUID.randomUUID(), scoring, 1);
            var entry = PointSubmission.freeze(plugin, rows, context).getFirst();
            assertEquals(scoring, entry.getRunId());
            assertNotEquals(context.ownerSessionId(), entry.getRunId());
            assertEquals(1, entry.getTeamId());
            assertFalse(entry.isTestRun());
        }
        var owner = UUID.randomUUID();
        var context =
                GameExecutionContext.forRunMode(GameRunMode.TEST_EVENT).testRound(owner, 2, 3);
        var entry = PointSubmission.freeze(plugin, rows, context).getFirst();
        assertEquals(owner, entry.getRunId());
        assertEquals(2, entry.getTeamId());
        assertTrue(entry.isTestRun());
    }

    private static final class Names extends PlayerManager {
        Names(ChampionshipsCore plugin) {
            super(plugin);
        }

        @Override
        public String getPlayerName(UUID id) {
            return "user";
        }
    }
}

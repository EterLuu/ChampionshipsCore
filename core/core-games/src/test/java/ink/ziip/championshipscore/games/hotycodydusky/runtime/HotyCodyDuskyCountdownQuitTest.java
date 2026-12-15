package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

class HotyCodyDuskyCountdownQuitTest {
    @Test
    void countdownQuitExcludesThePlayerOnceWithoutAwardingPreMatchSurvivalPoints()
            throws Exception {
        var area = InstanceFixture.isolated(HotyCodyDuskySession.class);
        var plugin = allocate(TestPlugin.class);
        var teams = allocate(TeamManager.class);
        set(teams, "cachedTeams", new ConcurrentHashMap<>());
        set(teams, "transientTeamByPlayer", new ConcurrentHashMap<>());
        set(plugin, "teamManager", teams);
        InstanceFixture.plugin(area, plugin);
        UUID id = UUID.randomUUID(), other = UUID.randomUUID();
        var team = new ChampionshipTeam(1, "red", "red", "", Set.of(id), null) {};
        set(teams, "cachedTeams", new ConcurrentHashMap<>(Map.of("red", team)));
        set(area, "teamDeathPlayers", new HashMap<>());
        InstanceFixture.roster(area, new ArrayList<>(List.of(id, other)));
        set(area, "deathPlayer", new ArrayList<>());
        set(area, "playerDeadTimes", new HashMap<>());
        InstanceFixture.stage(area.slot(), GameStageEnum.COUNTDOWN);
        Player player = proxy(Player.class, (p, m, a) -> id);
        var event = new PlayerQuitEvent(player, (String) null);
        area.handlePlayerQuit(event);
        area.handlePlayerQuit(event);
        assertEquals(List.of(id), area.getDeathPlayer());
        assertEquals(1, area.getSurvivedPlayerNums());
        assertEquals(Map.of(team, 1), field(area.getClass(), "teamDeathPlayers").get(area));
        assertTrue(((Map<?, ?>) field(area.getClass(), "playerDeadTimes").get(area)).isEmpty());
        assertTrue(area.slot().getPlayerPointsSnapshot().isEmpty());
    }
}

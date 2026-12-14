package ink.ziip.championshipscore;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.support.TestObjects;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;

class CoreFacadeTest {
    @Test
    void externalPluginsCanStillLinkTheStaticEntryAndTeamLookup() throws Exception {
        assertSame(boolean.class, ChampionshipsCore.class.getMethod("isLoaded").getReturnType());
        assertSame(String.class, ChampionshipTeam.class.getMethod("getName").getReturnType());
        var accessor = ChampionshipsCore.class.getMethod("getInstance");
        assertTrue(Modifier.isStatic(accessor.getModifiers()));
        assertSame(ChampionshipsCore.class, accessor.getReturnType());
        assertSame(
                TeamManager.class,
                ChampionshipsCore.class.getMethod("getTeamManager").getReturnType());
        assertSame(
                ChampionshipTeam.class,
                TeamManager.class.getMethod("getTeamByPlayer", Player.class).getReturnType());
        var plugin = TestObjects.allocate(ChampionshipsCore.class);
        var teams = TestObjects.allocate(TeamManager.class);
        TestObjects.set(plugin, "teamManager", teams);
        assertSame(teams, plugin.getTeamManager());
    }
}

package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.game.instance.InstanceFixture;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarConfiguration;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarFixture;
import ink.ziip.championshipscore.games.decarnival.runtime.DragonEggCarnivalSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

class NativeGameSidebarTest {
    @Test
    void dragonEggRowsKeepLiveScoresAndEggOwnershipFromEitherSideOrNeutralView() throws Exception {
        var config = SidebarConfiguration.parse(BundledYaml.load("scoreboards.yml"));
        var game = GameTypeEnum.DragonEggCarnival;
        var session = InstanceFixture.isolated(DragonEggCarnivalSession.class);
        var plugin = allocate(TestPlugin.class);
        var teams = allocate(TeamManager.class);
        set(plugin, "teamManager", teams);
        set(teams, "transientTeamByPlayer", new ConcurrentHashMap<>());
        var assignments = new ConcurrentHashMap<UUID, ChampionshipTeam>();
        set(teams, "formalTeamByPlayer", assignments);
        InstanceFixture.plugin(session, plugin);
        var right = new ChampionshipTeam(1, "Right", "red", "&c", null) {};
        var left = new ChampionshipTeam(2, "Left", "blue", "&9", null) {};
        var other = new ChampionshipTeam(3, "Other", "green", "&a", null) {};
        set(session, "teams", List.of(right, left));
        set(
                session,
                "teamAdvancements",
                java.util.Map.of(right, java.util.Set.of("end/dragon_egg")));
        set(session, "rightTeamPoints", 1250);
        set(session, "leftTeamPoints", 2);
        for (var viewer : Arrays.asList(right, left, other, null)) {
            var values = new HashMap<String, String>();
            var contribution =
                    SidebarFixture.contribution(
                            config, game, values, null, config.game(game).base().lines());
            if (viewer != null) assignments.put(contribution.viewer(), viewer);
            session.slot().contributeSidebar(contribution);
            assertEquals(right.getColoredName(), values.get("match.right"));
            assertEquals(left.getColoredName(), values.get("match.left"));
            assertEquals("1250", values.get("decarnival.right-points"));
            assertEquals("2", values.get("decarnival.left-points"));
            assertEquals(right.getColoredName(), values.get("decarnival.egg"));
            assertEquals("1", values.get("decarnival.round"));
            org.junit.jupiter.api.Assertions.assertFalse(
                    config.game(game).base().lines().toString().contains("/2"));
        }
    }
}

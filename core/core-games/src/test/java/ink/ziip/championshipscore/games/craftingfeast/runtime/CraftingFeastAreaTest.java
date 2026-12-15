package ink.ziip.championshipscore.games.craftingfeast.runtime;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.craftingfeast.CraftingFeastManager;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class CraftingFeastAreaTest {
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void acceptsNonEmptyTeamsWithoutAFourPlayerRequirement(int size) throws Exception {
        assertTrue(CraftingFeastSession.validRoster(List.of(team(size)), 8));
    }

    @Test
    void preservesCapacityAndUniqueNonEmptyRosterRequirements() throws Exception {
        var first = team(2);
        var second = team(3);
        assertTrue(CraftingFeastSession.validRoster(List.of(first, second), 2));
        assertFalse(CraftingFeastSession.validRoster(List.of(first, second), 1));
        assertFalse(CraftingFeastSession.validRoster(List.of(team(0)), 8));
        assertFalse(CraftingFeastSession.validRoster(List.of(), 8));
        set(second, "members", Set.of(first.getMembers().iterator().next(), UUID.randomUUID()));
        assertFalse(CraftingFeastSession.validRoster(List.of(first, second), 8));
    }

    @Test
    void onlyInteractiveFeastIntroductionUsesThreeMinutes() throws Exception {
        var plugin = allocate(TestPlugin.class);
        set(plugin, "server", proxy(org.bukkit.Server.class, (p, method, args) -> null));
        var config = allocate(CraftingFeastConfig.class);
        var area = new CraftingFeastManager(plugin).createSlot(config);
        set(config, "tutorialEnabled", true);
        assertEquals(180, area.introductionSeconds());
        set(config, "tutorialEnabled", false);
        assertEquals(90, area.introductionSeconds());
    }

    private static ChampionshipTeam team(int size) throws Exception {
        var team = allocate(ChampionshipTeam.class);
        Set<UUID> members = new LinkedHashSet<>();
        while (members.size() < size) members.add(UUID.randomUUID());
        set(team, "members", members);
        return team;
    }
}

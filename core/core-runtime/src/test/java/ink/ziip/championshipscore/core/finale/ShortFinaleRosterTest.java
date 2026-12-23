package ink.ziip.championshipscore.core.finale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class ShortFinaleRosterTest {
    private ChampionshipTeam team(int size) {
        var team = mock(ChampionshipTeam.class);
        var ids = new HashSet<UUID>();
        var players = new ArrayList<Player>();
        for (int i = 0; i < size; i++) {
            var id = UUID.randomUUID();
            ids.add(id);
            var player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            players.add(player);
        }
        when(team.getMembers()).thenReturn(ids);
        when(team.getOnlinePlayers()).thenReturn(players);
        return team;
    }

    @Test
    void allRegisteredMembersAreEnoughInEachFinale() {
        for (var game : GameTypeEnum.values()) {
            if (!FinaleGameRegistry.isRegistered(game)) continue;
            for (int size = 1; size <= 3; size++) {
                for (int other : List.of(1, 2, 3, 4)) {
                    var roster = FinaleRoster.capture(game, team(size), team(other), false);
                    assertNull(roster.failure());
                    assertEquals(size + other, roster.participants().size());
                }
            }
        }
    }
}

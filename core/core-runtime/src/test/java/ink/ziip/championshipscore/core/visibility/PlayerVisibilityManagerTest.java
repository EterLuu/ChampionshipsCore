package ink.ziip.championshipscore.core.visibility;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

class PlayerVisibilityManagerTest {
    @Test
    void adminQueryNamesTheReasonOfASidelinedCompetitorOnly() {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var games = plugin.getGameManager();
        var actors = new ActorPresenceRegistry();
        when(games.presence()).thenReturn(actors);
        when(games.getSpectatorManager().isGameSpectator(any()))
                .thenAnswer(call -> actors.isSpectating(call.getArgument(0)));
        var area = mock(ArenaSlot.class);
        when(area.getRunMode()).thenReturn(GameRunMode.EVENT);
        when(area.getGameTypeEnum()).thenReturn(GameTypeEnum.BattleBox);
        var competitor = UUID.randomUUID();
        var guest = UUID.randomUUID();
        actors.claim(area, List.of(competitor), false);
        actors.watch(guest, area);
        doReturn(area).when(games).getBasePlayerArea(competitor);
        doReturn(null).when(games).getBasePlayerArea(guest);
        doReturn(null).when(games).getPlayerSpectatorStatus(competitor);
        doReturn(area).when(games).getPlayerSpectatorStatus(guest);
        var manager = new PlayerVisibilityManager(plugin);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
            assertTrue(manager.describe(competitor).contains("身份=游戏玩家"));
            actors.sideline(competitor, area, SidelineReason.RESPAWNING);
            assertTrue(manager.describe(competitor).get(2).startsWith("身份=旁观参赛者（待复活）"));
            assertTrue(manager.describe(guest).get(2).startsWith("身份=观战者"));
        }
    }
}

package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Map;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class LazyPresetDemandTest {
    @Test
    void enterSessionMaterializesDeferredPresetBeforeResolvingMapConfig() throws Exception {
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var games = mock(GameManager.class, RETURNS_DEEP_STUBS);
        var areas = mock(ArenaSlotManager.class);
        UUID playerId = UUID.randomUUID();
        when(plugin.getGameManager()).thenReturn(games);
        when(games.presence().presenceOf(playerId).role())
                .thenReturn(ActorPresence.Role.LOBBY_IDLE);
        when(games.reservedOutsideMatch(playerId)).thenReturn(false);
        when(games.isGameManagerLoaded(GameTypeEnum.IAmNotARobot)).thenReturn(true);
        doReturn(areas).when(games).getAreaManager(GameTypeEnum.IAmNotARobot);
        when(areas.getMapConfig("trial")).thenReturn(null);

        var manager = PrepareFixture.create();
        set(manager, "plugin", plugin);
        set(manager, "flows", Map.of(GameTypeEnum.IAmNotARobot, mock(PrepareFlowDefinition.class)));

        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission("cc.admin")).thenReturn(true);

        manager.enterSession(player, GameTypeEnum.IAmNotARobot, "trial");

        verify(areas).demandMap("trial");
    }
}

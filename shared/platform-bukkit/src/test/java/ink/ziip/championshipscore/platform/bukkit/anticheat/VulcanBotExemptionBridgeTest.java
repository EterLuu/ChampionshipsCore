package ink.ziip.championshipscore.platform.bukkit.anticheat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class VulcanBotExemptionBridgeTest {
    @Test
    void attachesAndRevokesBypassPermissionOnlyForAuthorizedBots() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);

        UUID botId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        Player bot = mock(Player.class);
        Player human = mock(Player.class);
        PermissionAttachment attachment = mock(PermissionAttachment.class);
        when(bot.getUniqueId()).thenReturn(botId);
        when(bot.isOnline()).thenReturn(true);
        when(bot.addAttachment(plugin)).thenReturn(attachment);
        when(human.getUniqueId()).thenReturn(humanId);
        when(human.isOnline()).thenReturn(true);

        var bridge =
                new VulcanBotExemptionBridge(
                        plugin, candidate -> botId.equals(candidate.getUniqueId()));
        bridge.onJoin(new PlayerJoinEvent(bot, (net.kyori.adventure.text.Component) null));
        bridge.onJoin(new PlayerJoinEvent(human, (net.kyori.adventure.text.Component) null));

        verify(attachment).setPermission(VulcanBotExemptionBridge.BYPASS_PERMISSION, true);
        verify(human, never()).addAttachment(any());

        bridge.onQuit(new PlayerQuitEvent(bot, (net.kyori.adventure.text.Component) null, null));
        verify(bot).removeAttachment(attachment);
    }
}

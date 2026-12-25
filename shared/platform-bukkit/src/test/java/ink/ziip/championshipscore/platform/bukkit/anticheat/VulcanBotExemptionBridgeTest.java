package ink.ziip.championshipscore.platform.bukkit.anticheat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

class VulcanBotExemptionBridgeTest {
    private interface BotPlugin extends Plugin, VulcanBotExemptionBridge.BotSessionPolicy {}

    @Test
    void anExpiredAuthWindowRemovesTheTemporaryPermission() {
        var plugin = mock(BotPlugin.class);
        var player = mock(Player.class);
        var attachment = mock(PermissionAttachment.class);
        var scheduler = mock(EntityScheduler.class);
        var timeout = new AtomicReference<Consumer<ScheduledTask>>();
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.ownsBotSession(player)).thenReturn(true);
        when(plugin.authenticationWindowTicks()).thenReturn(2400L);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        when(player.getScheduler()).thenReturn(scheduler);
        when(player.addAttachment(plugin)).thenReturn(attachment);
        when(scheduler.runDelayed(eq(plugin), any(), isNull(), eq(2401L)))
                .thenAnswer(
                        call -> {
                            timeout.set(call.getArgument(1));
                            return mock(ScheduledTask.class);
                        });
        var bridge = new VulcanBotExemptionBridge(plugin, candidate -> true);
        bridge.onJoin(new PlayerJoinEvent(player, (net.kyori.adventure.text.Component) null));
        verify(attachment).setPermission(VulcanBotExemptionBridge.BYPASS_PERMISSION, true);
        when(plugin.ownsBotSession(player)).thenReturn(false);
        timeout.get().accept(null);
        assertFalse(bridge.isExempt(player));
        verify(player).removeAttachment(attachment);
    }

    @Test
    void lateQuitCannotRevokeTheReplacementConnectionsGrant() {
        var plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        UUID id = UUID.randomUUID();
        var old = mock(Player.class);
        var next = mock(Player.class);
        var first = mock(PermissionAttachment.class);
        var second = mock(PermissionAttachment.class);
        when(old.getUniqueId()).thenReturn(id);
        when(next.getUniqueId()).thenReturn(id);
        when(old.isOnline()).thenReturn(true);
        when(next.isOnline()).thenReturn(true);
        when(old.addAttachment(plugin)).thenReturn(first);
        when(next.addAttachment(plugin)).thenReturn(second);
        var bridge = new VulcanBotExemptionBridge(plugin, player -> true);
        bridge.onJoin(new PlayerJoinEvent(old, (net.kyori.adventure.text.Component) null));
        bridge.onJoin(new PlayerJoinEvent(next, (net.kyori.adventure.text.Component) null));
        verify(old).removeAttachment(first);
        verify(second).setPermission(VulcanBotExemptionBridge.BYPASS_PERMISSION, true);
        bridge.onQuit(new PlayerQuitEvent(old, (net.kyori.adventure.text.Component) null, null));
        bridge.refresh(next);
        verify(next).addAttachment(plugin);
        verify(next, never()).removeAttachment(any());
        bridge.revoke(next);
        verify(next).removeAttachment(second);
    }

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

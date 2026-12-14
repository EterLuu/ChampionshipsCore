package ink.ziip.championshipscore.api.game.laser.presentation;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.github.retrooper.packetevents.event.EventManager;
import com.github.retrooper.packetevents.event.PacketListenerPriority;

import net.kyori.adventure.text.Component;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

class LaserZoomTest {
    @Test
    void quitForgetsScopeWithoutResendingAbilitiesToTheDepartingPlayer() {
        var manager =
                proxy(
                        PluginManager.class,
                        (p, m, a) -> {
                            assertEquals("registerEvents", m.getName());
                            return null;
                        });
        var server = proxy(Server.class, (p, m, a) -> manager);
        var plugin = proxy(Plugin.class, (p, m, a) -> server);
        UUID id = UUID.randomUUID();
        var sends = new AtomicInteger();
        try (var zoom = new LaserZoom(plugin, new EventManager())) {
            assertEquals(PacketListenerPriority.HIGHEST, zoom.getPriority());
            Player first = player(id, sends);
            zoom.setAiming(first, true);
            zoom.setAiming(first, true);
            zoom.onQuit(
                    new PlayerQuitEvent(
                            first, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
            assertEquals(1, sends.get());
            Player reconnect = player(id, sends);
            zoom.setAiming(reconnect, true);
            assertEquals(2, sends.get());
            zoom.setAiming(reconnect, false);
        }
    }

    private Player player(UUID id, AtomicInteger sends) {
        return proxy(
                Player.class,
                (p, m, a) ->
                        switch (m.getName()) {
                            case "getUniqueId" -> id;
                            case "getFlySpeed" -> 0.1F;
                            case "setFlySpeed" -> {
                                assertEquals(0.1F, a[0]);
                                sends.incrementAndGet();
                                yield null;
                            }
                            default -> throw new AssertionError(m.getName());
                        });
    }

    @Test
    void scopedFovUsesTheStrongerScopeMultiplier() {
        assertEquals(2.0F, LaserZoom.scopedFovDenominator(0.1F), 1.0E-6F);
        assertEquals(0.0F, LaserZoom.scopedFovDenominator(0.0F), 1.0E-6F);
    }
}

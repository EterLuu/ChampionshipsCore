package ink.ziip.championshipscore.core.listener;

import static ink.ziip.championshipscore.support.TestObjects.proxy;

import static org.junit.jupiter.api.Assertions.*;

import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

class BootstrapAdmissionGateTest {
    @Test
    void bothAdmissionPathsWaitForReadinessAndLeaveOtherDenialsAlone() {
        var ready = new AtomicBoolean();
        var gate = new BootstrapAdmissionGate(ready::get);
        var address = InetAddress.getLoopbackAddress();
        var pre = new AsyncPlayerPreLoginEvent("Player", address, UUID.randomUUID(), false, null);
        var login =
                new PlayerLoginEvent(proxy(Player.class, (p, m, a) -> null), "localhost", address);
        gate.onPreLogin(pre);
        gate.onLogin(login);
        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, pre.getLoginResult());
        assertEquals(PlayerLoginEvent.Result.KICK_OTHER, login.getResult());
        assertEquals(pre.kickMessage(), login.kickMessage());
        ready.set(true);
        gate.onPreLogin(pre);
        gate.onLogin(login);
        assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, pre.getLoginResult());
        assertEquals(PlayerLoginEvent.Result.KICK_OTHER, login.getResult());
        pre.allow();
        login.allow();
        gate.onPreLogin(pre);
        gate.onLogin(login);
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, pre.getLoginResult());
        assertEquals(PlayerLoginEvent.Result.ALLOWED, login.getResult());
    }
}

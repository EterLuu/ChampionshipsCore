package ink.ziip.championshipscore.authproxy;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.auth.ForwardingTicketMode;
import ink.ziip.championshipscore.auth.ProxyForwardingTicket;

import net.md_5.bungee.api.connection.PendingConnection;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PlayerHandshakeEvent;
import net.md_5.bungee.api.event.PreLoginEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.protocol.packet.Handshake;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.UUID;

class ProxyForwardingListenerTest {
    private static final String SECRET = "a".repeat(32);
    private final UUID id = UUID.randomUUID();
    private final InetSocketAddress address = new InetSocketAddress("127.0.0.1", 1234);
    private String username = "Player";
    private final PendingConnection connection =
            (PendingConnection)
                    Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[] {PendingConnection.class},
                            (proxy, method, args) ->
                                    switch (method.getName()) {
                                        case "getName" -> username;
                                        case "setOnlineMode" -> null;
                                        case "setUniqueId" -> {
                                            assertEquals(id, args[0]);
                                            yield null;
                                        }
                                        case "getAddress" -> address;
                                        case "hashCode" -> System.identityHashCode(proxy);
                                        case "equals" -> proxy == args[0];
                                        default -> throw new AssertionError(method);
                                    });
    private final ProxiedPlayer player =
            (ProxiedPlayer)
                    Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[] {ProxiedPlayer.class},
                            (proxy, method, args) ->
                                    switch (method.getName()) {
                                        case "getPendingConnection" -> connection;
                                        case "getUniqueId" -> id;
                                        default -> throw new AssertionError(method);
                                    });
    private final Handshake handshake = new Handshake(1, "host;cct=bad;cct=again\0FML\0", 25565, 2);

    @Test
    void legacyPrefixDoesNotGrantSignedBotIdentity() {
        username = "autobot_01";
        var listener = new ProxyForwardingListener(SECRET);
        listener.onHandshake(new PlayerHandshakeEvent(connection, handshake));
        var profile = new ProxyIdentityClient.LoginProfile();
        profile.uuid = id.toString().replace("-", "");
        var event = new PreLoginEvent(connection, (ignored, failure) -> {});
        ChampionshipsAuthProxyPlugin.forwardAllowed(event, profile, listener);
        var verifier =
                new ProxyForwardingTicket.Verifier(
                        ForwardingTicketMode.REQUIRED, SECRET, Duration.ofSeconds(60));
        assertTrue(verifier.verify(handshake.getHost(), username, id, address.getAddress()));
        String token = ProxyForwardingTicket.extractToken(handshake.getHost());
        byte[] signed = java.util.Base64.getUrlDecoder().decode(token);
        assertEquals(0, signed[1 + Long.BYTES + 12]);
    }

    @Test
    void stripsUntrustedMarkersEvenWithoutMinting() {
        var listener = new ProxyForwardingListener("");
        listener.onHandshake(new PlayerHandshakeEvent(connection, handshake));
        listener.allowed(connection, id, false);
        assertEquals("host\0FML\0", handshake.getHost());
    }

    @Test
    void stampsInitialLoginAndRefreshesForEveryBackendUntilDisconnect() {
        var listener = new ProxyForwardingListener(SECRET);
        var verifier =
                new ProxyForwardingTicket.Verifier(
                        ForwardingTicketMode.REQUIRED, SECRET, Duration.ofSeconds(60));
        listener.onHandshake(new PlayerHandshakeEvent(connection, handshake));
        assertEquals("host\0FML\0", handshake.getHost());
        listener.allowed(connection, id, true);
        assertTrue(verifier.verify(handshake.getHost(), "Player", id, address.getAddress()));
        var event = new ServerConnectEvent(player, null);
        for (int i = 0; i < 3; i++) {
            listener.onServerConnect(event);
            assertTrue(verifier.verify(handshake.getHost(), "Player", id, address.getAddress()));
            assertEquals("host\0FML\0", ProxyForwardingTicket.stripMarker(handshake.getHost()));
        }
        String last = handshake.getHost();
        event.setCancelled(true);
        listener.onServerConnect(event);
        assertEquals(last, handshake.getHost());
        listener.onDisconnect(new PlayerDisconnectEvent(player));
        event.setCancelled(false);
        listener.onServerConnect(event);
        assertEquals(last, handshake.getHost());
    }

    @Test
    void cancelledPreLoginDiscardsHandshake() {
        var listener = new ProxyForwardingListener(SECRET);
        listener.onHandshake(new PlayerHandshakeEvent(connection, handshake));
        var event = new PreLoginEvent(connection, (ignored, failure) -> {});
        event.setCancelled(true);
        listener.discardCancelled(event);
        assertThrows(IllegalStateException.class, () -> listener.allowed(connection, id, false));
    }
}

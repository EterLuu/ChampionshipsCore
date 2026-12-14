package ink.ziip.championshipscore.authproxy;

import ink.ziip.championshipscore.auth.ProxyForwardingTicket;

import net.md_5.bungee.api.connection.PendingConnection;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PlayerHandshakeEvent;
import net.md_5.bungee.api.event.PreLoginEvent;
import net.md_5.bungee.api.event.ServerConnectEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;
import net.md_5.bungee.event.EventPriority;
import net.md_5.bungee.protocol.packet.Handshake;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public final class ProxyForwardingListener implements Listener {
    private final Map<PendingConnection, HandshakeRecord> handshakes =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private long lastCleanup = System.nanoTime();
    private final ProxyForwardingTicket signer;

    private record HandshakeRecord(Handshake handshake, String cleanHost, Boolean bot) {}

    ProxyForwardingListener(String secret) {
        signer =
                secret == null || secret.isBlank() || "change-me".equals(secret.trim())
                        ? null
                        : new ProxyForwardingTicket(secret);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHandshake(PlayerHandshakeEvent event) {
        Handshake handshake = event.getHandshake();
        String host = ProxyForwardingTicket.stripMarker(handshake.getHost());
        handshake.setHost(host);
        if (signer == null || handshake.getRequestedProtocol() == 1) return;
        synchronized (handshakes) {
            // Aborted handshakes can disappear without ever creating a ProxiedPlayer.
            long now = System.nanoTime();
            if (now - lastCleanup >= TimeUnit.MINUTES.toNanos(1)) {
                handshakes.keySet().removeIf(connection -> !connection.isConnected());
                lastCleanup = now;
            }
            handshakes.put(event.getConnection(), new HandshakeRecord(handshake, host, null));
        }
    }

    void allowed(PendingConnection connection, UUID uuid, boolean bot) {
        if (signer == null) return;
        HandshakeRecord record = handshakes.get(connection);
        if (record == null) throw new IllegalStateException("Missing login handshake");
        HandshakeRecord approved = new HandshakeRecord(record.handshake, record.cleanHost, bot);
        stamp(approved, connection, uuid);
        handshakes.replace(connection, record, approved);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onServerConnect(ServerConnectEvent event) {
        if (signer == null || event.isCancelled()) return;
        PendingConnection connection = event.getPlayer().getPendingConnection();
        HandshakeRecord record = handshakes.get(connection);
        if (record != null && record.bot != null)
            stamp(record, connection, event.getPlayer().getUniqueId());
    }

    private void stamp(HandshakeRecord record, PendingConnection connection, UUID uuid) {
        String token =
                signer.mint(
                        connection.getName(),
                        uuid,
                        connection.getAddress().getAddress(),
                        record.bot);
        record.handshake.setHost(ProxyForwardingTicket.attachToken(record.cleanHost, token));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void discardCancelled(PreLoginEvent event) {
        if (event.isCancelled()) handshakes.remove(event.getConnection());
    }

    @EventHandler
    public void onDisconnect(PlayerDisconnectEvent event) {
        handshakes.remove(event.getPlayer().getPendingConnection());
    }
}

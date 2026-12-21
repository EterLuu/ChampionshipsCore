package ink.ziip.championshipscore.worker.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ink.ziip.championshipscore.auth.ForwardingTicketMode;
import ink.ziip.championshipscore.auth.ProxyForwardingTicket;

import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Duration;
import java.util.UUID;

class WorkerForwardingListenerTest {

    @Test
    void verifiesForwardingBeforeAdmissionAndRejectsReplays() throws Exception {
        String secret = "x".repeat(32);
        var verifier =
                new ProxyForwardingTicket.Verifier(
                        ForwardingTicketMode.REQUIRED, secret, Duration.ofSeconds(60));
        var listener = new WorkerForwardingListener(verifier, "ticket rejected");
        UUID id = UUID.randomUUID();
        InetAddress address = InetAddress.getLoopbackAddress();
        String token = new ProxyForwardingTicket(secret).mint("Player", id, address, false);
        String host = ProxyForwardingTicket.attachToken("host", token) + ":25565";
        var accepted = event(host, id, address);
        listener.onPreLogin(accepted);
        assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, accepted.getLoginResult());
        for (String invalid : new String[] {host, "host:25565", "host;cct=bad"}) {
            var rejected = event(invalid, id, address);
            listener.onPreLogin(rejected);
            assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, rejected.getLoginResult());
            assertEquals(
                    net.kyori.adventure.text.Component.text("ticket rejected"),
                    rejected.kickMessage());
        }
    }

    private static AsyncPlayerPreLoginEvent event(String hostname, UUID id, InetAddress address) {
        return new AsyncPlayerPreLoginEvent(
                "Player", address, address, id, false, null, hostname, null) {
            @Override
            public String getName() {
                return "Player";
            }

            @Override
            public UUID getUniqueId() {
                return id;
            }
        };
    }
}

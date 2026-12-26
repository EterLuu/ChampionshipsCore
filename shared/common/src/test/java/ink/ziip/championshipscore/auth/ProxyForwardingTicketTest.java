package ink.ziip.championshipscore.auth;

import static ink.ziip.championshipscore.auth.ProxyForwardingTicket.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import java.util.stream.IntStream;

class ProxyForwardingTicketTest {
    private static final String SECRET = "0123456789abcdef".repeat(2);
    private static final UUID ID = UUID.randomUUID();
    private static final InetAddress IP = InetAddress.getLoopbackAddress();
    private static final long NOW = 1800000000000L;
    private final ProxyForwardingTicket signer = new ProxyForwardingTicket(SECRET);

    private Verifier verifier(ForwardingTicketMode mode, int capacity) {
        return new Verifier(
                mode,
                SECRET,
                Duration.ofSeconds(60),
                Duration.ofSeconds(30),
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC),
                capacity);
    }

    private String host(long issued) {
        return attachToken("play.example.com", signer.mint("Player", ID, IP, true, issued));
    }

    @Test
    void ticketOnlyChangesTheHostnameInBungeeForwarding() {
        String suffix = "\0" + IP.getHostAddress() + "\0" + ID + "\0[]";
        String marked = attachToken("host" + suffix, extractToken(host(NOW)));
        String[] fields = marked.split("\0");
        assertArrayEquals(
                new String[] {
                    "host;cct=" + extractToken(marked), IP.getHostAddress(), ID.toString(), "[]"
                },
                fields);
        assertTrue(Verifier.disabled().verify(fields[0], "Player", ID, IP));
        assertTrue(verifier(ForwardingTicketMode.REQUIRED, 16).verify(fields[0], "Player", ID, IP));
        assertEquals("host" + suffix, stripMarker(marked));
    }

    @Test
    void stripsEveryMarkerAndPreservesPortsAndForgeSuffixes() {
        String token = extractToken(host(NOW));
        assertEquals(72, token.length());
        assertEquals(54, Base64.getUrlDecoder().decode(token).length);
        assertEquals("host:25565", stripMarker("host;cct=bad;cct=second:25565"));
        assertEquals("host\0FML\0", stripMarker("host;cct=\0FML;cct=hidden\0"));
        for (String base : new String[] {"play.example.com", "[2001:db8::1]", "2001:db8::2"}) {
            String stamped = attachToken(base + ";cct=old\0FML\0", token);
            assertEquals(base + ";cct=" + token + "\0FML\0", stamped);
            assertEquals(token, extractToken(stamped));
            assertEquals(token, extractToken(base + ";cct=" + token + ":25565"));
            assertEquals(token, extractToken(base + ";cct=" + token));
        }
    }

    @Test
    void modesAndSecretValidation() {
        assertEquals(
                ForwardingTicketMode.OPTIONAL,
                ForwardingTicketMode.parse(" optional ", ForwardingTicketMode.REQUIRED));
        assertEquals(
                ForwardingTicketMode.REQUIRED,
                ForwardingTicketMode.parse("unknown", ForwardingTicketMode.REQUIRED));
        assertTrue(Verifier.disabled().verify(";cct=bad", null, null, null));
        for (String weak : new String[] {"", "change-me", "a".repeat(31), " ".repeat(32)})
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            new Verifier(
                                    ForwardingTicketMode.REQUIRED, weak, Duration.ofSeconds(60)));
        Verifier optional = verifier(ForwardingTicketMode.OPTIONAL, 16);
        assertTrue(optional.verify("host:25565", "player", ID, IP));
        assertFalse(verifier(ForwardingTicketMode.REQUIRED, 16).verify("host", "player", ID, IP));
        String good = host(NOW);
        for (String invalid :
                new String[] {
                    "host;cct=",
                    "host;cct=bad",
                    good + ";cct=other",
                    good + ":abc",
                    good + "=",
                    host(NOW - 60001),
                    host(NOW + 30001)
                }) {
            assertFalse(optional.verify(invalid, "player", ID, IP));
        }
        assertTrue(optional.verify(good, "player", ID, IP));
        assertFalse(optional.verify(good, "player", ID, IP));
    }

    @Test
    void bindsEveryForwardedFieldAndChecksTimeBoundaries() throws Exception {
        Verifier verifier = verifier(ForwardingTicketMode.REQUIRED, 16);
        String host = host(NOW);
        assertFalse(verifier.verify(host, "Another", ID, IP));
        assertFalse(verifier.verify(host, "Player", UUID.randomUUID(), IP));
        assertFalse(verifier.verify(host, "Player", ID, InetAddress.getByName("192.0.2.1")));
        for (int index : new int[] {0, 8, 10, 21, 53}) {
            byte[] raw = Base64.getUrlDecoder().decode(extractToken(host));
            raw[index] ^= 1;
            assertFalse(
                    verifier.verify(
                            attachToken(
                                    "host",
                                    Base64.getUrlEncoder().withoutPadding().encodeToString(raw)),
                            "Player",
                            ID,
                            IP));
        }
        assertTrue(verifier.verify(host, "PLAYER", ID, IP));
        assertTrue(verifier.verify(host(NOW - 60000), "Player", ID, IP));
        assertTrue(verifier.verify(host(NOW + 30000), "Player", ID, IP));
        assertFalse(verifier.verify(host(NOW - 60001), "Player", ID, IP));
        assertFalse(verifier.verify(host(NOW + 30001), "Player", ID, IP));
    }

    @Test
    void onlyOneConcurrentAttemptWinsPerBackendEvenAfterCapacityEviction() {
        Verifier core = verifier(ForwardingTicketMode.REQUIRED, 2);
        String host = host(NOW);
        assertEquals(
                1,
                IntStream.range(0, 64)
                        .parallel()
                        .filter(i -> core.verify(host, "Player", ID, IP))
                        .count());
        assertTrue(verifier(ForwardingTicketMode.REQUIRED, 2).verify(host, "Player", ID, IP));
        assertTrue(core.verify(host(NOW + 1), "Player", ID, IP));
        assertTrue(core.verify(host(NOW + 2), "Player", ID, IP));
        assertFalse(core.verify(host, "Player", ID, IP));
    }
}

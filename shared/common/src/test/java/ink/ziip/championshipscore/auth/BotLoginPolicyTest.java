package ink.ziip.championshipscore.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.List;

final class BotLoginPolicyTest {
    @Test
    void acceptsOnlyNumericNetworksAndMatchesPartialBytesInBothFamilies() {
        for (String invalid :
                List.of(
                        "example.com/24",
                        "localhost/8",
                        "127.1/8",
                        "::1%lo/64",
                        "1.2.3.4/33",
                        "::/129",
                        "10.0.0.1/+8")) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> BotLoginPolicy.of("bot", List.of(invalid)));
        }
        var policy = BotLoginPolicy.of("bot", List.of("10.0.0.128/25", "2001:db8:8000::/33"));
        assertTrue(policy.allows("bot", InetAddress.ofLiteral("10.0.0.128")));
        assertFalse(policy.allows("bot", InetAddress.ofLiteral("10.0.0.127")));
        assertTrue(policy.allows("bot", InetAddress.ofLiteral("2001:db8:ffff::1")));
        assertFalse(policy.allows("bot", InetAddress.ofLiteral("2001:db8:7fff::1")));
        assertTrue(policy.allows("alt", InetAddress.ofLiteral("10.0.0.129"), true, policy.cidrs()));
        assertThrows(UnsupportedOperationException.class, () -> policy.cidrs().clear());
    }

    @Test
    void restrictsBotNamesToConfiguredNetworksButLeavesNormalPlayersUnchanged() throws Exception {
        BotLoginPolicy policy = BotLoginPolicy.of("autobot", List.of("10.20.0.0/16"));
        assertTrue(policy.allows("regular", InetAddress.getByName("192.168.1.1")));
        assertTrue(policy.allows("autobot00", InetAddress.getByName("10.20.4.5")));
        assertFalse(policy.allows("autobot00", InetAddress.getByName("10.21.4.5")));
    }

    @Test
    void emptyNetworkIsFailClosedForBotNames() throws Exception {
        BotLoginPolicy policy = BotLoginPolicy.of("autobot", List.of());
        assertFalse(policy.allows("autobot00", InetAddress.getByName("127.0.0.1")));
    }

    @Test
    void authoritativePerBotMetadataOverridesTheLocalPrefixPolicy() throws Exception {
        BotLoginPolicy policy = BotLoginPolicy.of("autobot", List.of("10.20.0.0/16"));
        assertTrue(
                policy.allows(
                        "autobot00",
                        InetAddress.getByName("192.168.1.4"),
                        true,
                        List.of("192.168.0.0/16")));
        assertFalse(
                policy.allows(
                        "autobot00",
                        InetAddress.getByName("10.20.1.4"),
                        true,
                        List.of("192.168.0.0/16")));
        assertTrue(
                policy.allows("autobot00", InetAddress.getByName("203.0.113.4"), false, List.of()));
    }
}

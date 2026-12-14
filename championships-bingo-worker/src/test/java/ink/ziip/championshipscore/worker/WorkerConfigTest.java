package ink.ziip.championshipscore.worker;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

class WorkerConfigTest {
    @Test
    void testOptInDefaultsOffAndOnlyExplicitBooleanTrueEnablesTests() throws Exception {
        YamlConfiguration config;
        try (var input = WorkerConfigTest.class.getResourceAsStream("/config.yml")) {
            config =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(input), StandardCharsets.UTF_8));
        }
        config.set("enabled", true);
        assertFalse(WorkerConfig.load(config).testEnabled());
        config.set("test", null);
        assertFalse(WorkerConfig.load(config).testEnabled());
        config.set("test.enabled", "true");
        assertFalse(WorkerConfig.load(config).testEnabled());
        config.set("test.enabled", true);
        assertTrue(WorkerConfig.load(config).testEnabled());
    }

    @Test
    void forwardingDefaultsOffAndInvalidRequiredSecretKeepsLoginClosed() throws Exception {
        try (var input = WorkerConfigTest.class.getResourceAsStream("/config.yml")) {
            var config =
                    YamlConfiguration.loadConfiguration(
                            new InputStreamReader(
                                    Objects.requireNonNull(input), StandardCharsets.UTF_8));
            assertFalse(WorkerConfig.load(config).forwardingVerifier().enabled());
            config.set("forwarding-ticket", null);
            assertFalse(WorkerConfig.load(config).forwardingVerifier().enabled());
            config.set("forwarding-ticket.mode", "REQUIRED");
            var verifier = WorkerConfig.load(config).forwardingVerifier();
            assertTrue(verifier.enabled());
            assertFalse(
                    verifier.verify(
                            "host",
                            "Player",
                            java.util.UUID.randomUUID(),
                            java.net.InetAddress.getLoopbackAddress()));
        }
    }
}

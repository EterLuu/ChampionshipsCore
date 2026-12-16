package ink.ziip.championshipscore.shared.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.HashMap;

class ConfigUpgradeTest {
    @Test
    void runsOnlyPendingStepsAndPrunesOnlyExplicitKeys() {
        var values = new HashMap<String, Object>();
        values.put(ConfigUpgrade.VERSION, 27);
        values.put("custom", "keep");
        values.put("obsolete", 1);
        Runnable[] steps = {
            () -> values.remove("obsolete"),
            () -> values.put("added", values.get(ConfigUpgrade.VERSION))
        };
        for (int pass = 0; pass < 2; pass++)
            assertEquals(
                    pass == 0,
                    ConfigUpgrade.upgrade(
                            values.get(ConfigUpgrade.VERSION),
                            27,
                            v -> values.put(ConfigUpgrade.VERSION, v),
                            steps));
        assertEquals(29, values.get(ConfigUpgrade.VERSION));
        assertEquals(28, values.get("added"));
        assertEquals("keep", values.get("custom"));
        assertFalse(values.containsKey("obsolete"));
    }

    @Test
    void failureDoesNotAdvanceVersion() {
        assertThrows(
                IllegalStateException.class,
                () ->
                        ConfigUpgrade.upgrade(
                                1,
                                1,
                                v -> fail(),
                                () -> {
                                    throw new IllegalStateException();
                                }));
    }
}

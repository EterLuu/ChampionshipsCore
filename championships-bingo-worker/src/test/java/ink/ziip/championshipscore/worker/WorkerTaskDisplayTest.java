package ink.ziip.championshipscore.worker;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.bingo.FrozenBingoTaskText;
import ink.ziip.championshipscore.protocol.BingoTaskSpec;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class WorkerTaskDisplayTest {
    static Map<String, String> stone() {
        var fields =
                new HashMap<>(
                        new FrozenBingoTaskText(Component.text("Stone"), List.of()).attributes());
        fields.put("display.material", "STONE");
        fields.put("display.amount", "1");
        fields.put("display.glow", "false");
        fields.put("material", "STONE");
        fields.put("count", "1");
        return Map.copyOf(fields);
    }

    @Test
    void frozenDisplayNeverComputesCountFromTargetOrExpandsNamesAgain() {
        var text =
                new FrozenBingoTaskText(
                        Component.translatable("item.minecraft.diamond")
                                .append(Component.text("%name%")),
                        List.of(Component.text("{0} %name%")));
        var fields = new HashMap<>(text.attributes());
        fields.put("display.material", "RABBIT_FOOT");
        fields.put("display.amount", "7");
        fields.put("display.glow", "false");
        fields.put("statistic", "WALK_ONE_CM");
        fields.put("target", "12000");
        var display = WorkerTaskDisplay.from(new BingoTaskSpec(0, "walk", "statistic", fields));
        assertEquals(Material.RABBIT_FOOT, display.icon());
        assertEquals("minecraft:rabbit_foot", display.icon().key().asString());
        assertEquals(7, display.amount());
        assertFalse(display.glows());
        assertEquals(text, display.text());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "display.material",
                "display.amount",
                "display.glow",
                "display.name",
                "display.text-version",
                "display.lore-size"
            })
    void incompleteSnapshotsFailAtAdmission(String key) {
        var fields = new HashMap<>(stone());
        fields.remove(key);
        assertThrows(
                IllegalArgumentException.class,
                () -> WorkerTaskDisplay.from(new BingoTaskSpec(0, "stone", "item", fields)));
    }

    @Test
    void rejectsBadIconsAmountFlagsAndCorruptLore() {
        for (var change :
                List.of(
                        Map.of("display.amount", "0"),
                        Map.of("display.amount", "-1"),
                        Map.of("display.glow", "no"),
                        Map.of("display.material", "UNKNOWN_ICON"),
                        Map.of("display.icon-key", "!"),
                        Map.of("display.lore-size", "1", "display.lore.0", "{"))) {
            var fields = new HashMap<>(stone());
            fields.putAll(change);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> WorkerTaskDisplay.from(new BingoTaskSpec(0, "stone", "item", fields)),
                    change.toString());
        }
    }
}

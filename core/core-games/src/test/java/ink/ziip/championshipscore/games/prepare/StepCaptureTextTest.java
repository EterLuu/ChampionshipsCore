package ink.ziip.championshipscore.games.prepare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.support.BundledYaml;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@ExtendWith(ConfigurationStateExtension.class)
class StepCaptureTextTest {
    @Test
    void everyPrepareStepRendersDescriptionStateAndActionInsteadOfConfigurationKeys()
            throws Exception {
        var document = BundledYaml.load("gui.yml");
        activate(document);
        String item = "map-editor.menus.step-list.items.step";
        var plain = PlainTextComponentSerializer.plainText();
        for (StepCaptureType type : StepCaptureType.values()) {
            String actionPath =
                    item
                            + ".actions."
                            + type.name().toLowerCase(Locale.ROOT).replace('_', '-')
                            + ".title";
            assertTrue(document.isString(actionPath), actionPath);
            var action = GuiConfig.component(actionPath);
            String label = plain.serialize(action);
            var rendered =
                    GuiConfig.lines(
                            item + ".lore",
                            Map.of(
                                    "number",
                                    1,
                                    "title",
                                    "测试步骤",
                                    "description",
                                    "设置目标位置",
                                    "state",
                                    "待设置",
                                    "action",
                                    action));
            assertEquals(
                    List.of("设置目标位置", "待设置", label),
                    rendered.stream().map(LegacyText::component).map(plain::serialize).toList(),
                    type.name());
            assertFalse(label.contains("%"), label);
            assertFalse(label.startsWith("map-editor."), label);
        }
    }

    private static void activate(YamlConfiguration document) throws ReflectiveOperationException {
        Field field = GuiConfig.class.getDeclaredField("active");
        field.setAccessible(true);
        field.set(null, document);
    }
}

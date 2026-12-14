package ink.ziip.championshipscore.core.config.message;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

class LanguageResourcesTest {
    @Test
    void messageDocumentsMatchTheirDeclaredConfigurationKeys() {
        for (var entry :
                java.util.Map.of(
                                MessageConfig.class,
                                "message.yml",
                                ScheduleMessageConfig.class,
                                "schedule-message.yml")
                        .entrySet()) {
            var declared = new HashSet<String>();
            for (var field :
                    ink.ziip.championshipscore.core.config.ConfigurationFields.of(entry.getKey())) {
                var option = field.getAnnotation(ConfigOption.class);
                if (option != null) declared.add(option.path());
            }
            if (entry.getKey() == MessageConfig.class) {
                var styles = resource("message.yml");
                String root =
                        ink.ziip.championshipscore.core.presentation.display.WorldTextStyles.PATH;
                var keys =
                        ink.ziip.championshipscore.core.presentation.display.TextDisplayStyle.KEYS;
                keys.forEach(key -> declared.add(root + ".defaults." + key));
                for (var profile :
                        ink.ziip.championshipscore.core.presentation.display.WorldTextStyles.Profile
                                .values()) {
                    var section = styles.getConfigurationSection(profile.path());
                    assertNotNull(section, profile.path());
                    for (String key : section.getKeys(false)) {
                        assertTrue(keys.contains(key), profile.path() + "." + key);
                        declared.add(profile.path() + "." + key);
                    }
                }
                for (String key : List.of("columns", "style", "entry", "separator"))
                    declared.add(MaterialDisplayFormat.PATH + key);
                ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.KEYS.forEach(
                        key ->
                                declared.add(
                                        ink.ziip.championshipscore.shared.presentation
                                                        .PlayerTextFormat.PREFIX
                                                + key));
            }
            var configured = new HashSet<>(leafKeys(resource(entry.getValue())));
            configured.remove("dont-edit-this.version");
            configured.removeIf(key -> key.startsWith("code-text."));
            assertEquals(declared, configured, entry.getValue());
        }
    }

    @Test
    void bingoLocalesShareKeysAndContainVoteMenuTitles() {
        var chinese = resource("bingo/lang/zh_CN.yml");
        var english = resource("bingo/lang/en_US.yml");
        assertEquals(leafKeys(chinese), leafKeys(english));
        for (var language : List.of(chinese, english)) {
            for (String key :
                    List.of(
                            "vote.menu_title",
                            "difficulty_vote.menu_title",
                            "lines_vote.menu_title",
                            "genesis.menu_title"))
                assertFalse(language.getString(key, "").isBlank(), key);
        }
    }

    private static YamlConfiguration resource(String name) {
        return BundledYaml.load(name);
    }

    private static Set<String> leafKeys(YamlConfiguration yaml) {
        return yaml.getKeys(true).stream()
                .filter(key -> !yaml.isConfigurationSection(key))
                .collect(java.util.stream.Collectors.toSet());
    }
}

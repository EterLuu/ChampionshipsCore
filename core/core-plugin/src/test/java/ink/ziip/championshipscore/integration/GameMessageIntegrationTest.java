package ink.ziip.championshipscore.integration;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

@ExtendWith(ConfigurationStateExtension.class)
class GameMessageIntegrationTest {
    private static final String KEY = "admin.feedback.info";

    private static MessageConfig config() throws Exception {

        var plugin = allocate(ChampionshipsCore.class);
        return new MessageConfig(plugin);
    }

    private static YamlConfiguration defaults() {
        return YamlConfiguration.loadConfiguration(
                new InputStreamReader(
                        GameMessageIntegrationTest.class.getResourceAsStream("/message.yml"),
                        StandardCharsets.UTF_8));
    }

    @Test
    void everyProductionTextReferenceExistsAndSourceContainsNoHanCharacters() throws Exception {
        var defaults = defaults();
        var reference =
                Pattern.compile(
                        "MessageConfig\\.(?:codeText|logText|legacyText|sidebarTemplate)\\(\\s*\"([^\"]+)\"");
        var errors = new ArrayList<String>();
        var fieldReads = new java.util.HashSet<String>();
        var messageField = Pattern.compile("\\b(\\w+Messages)\\s*\\.\\s*([A-Z][A-Z0-9_]*)\\b");
        for (String module :
                java.util.List.of("core-spi", "core-runtime", "core-games", "core-plugin"))
            try (var sources = Files.walk(Path.of("..", module, "src/main/java"))) {
                for (var source :
                        sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String text = Files.readString(source);
                    if (text.codePoints()
                            .anyMatch(
                                    c ->
                                            Character.UnicodeScript.of(c)
                                                    == Character.UnicodeScript.HAN))
                        errors.add(source + " contains Han characters");
                    var fields = messageField.matcher(text);
                    while (fields.find()) fieldReads.add(fields.group(1) + "." + fields.group(2));
                    var matcher = reference.matcher(text);
                    while (matcher.find())
                        if (!defaults.isString(matcher.group(1)))
                            errors.add(source + " has missing message: " + matcher.group(1));
                }
            }
        for (var field :
                ink.ziip.championshipscore.core.config.ConfigurationFields.of(
                        MessageConfig.class)) {
            String name = field.getDeclaringClass().getSimpleName() + "." + field.getName();
            if (!fieldReads.contains(name)) errors.add("No production reader for " + name);
        }
        assertEquals(java.util.List.of(), errors);
    }

    @Test
    void reloadAppliesOverridesAndRemovingThemRestoresBundledDefaults() throws Exception {
        var config = config();
        var document = defaults();
        // Trigger enum initialization before replacing its labels.
        RiptideLevelType.MATH.displayName();
        document.set(KEY, "[%arg2%] %arg1% / %arg2%");
        document.set("games.RiptideRush.level-type.math.name", "custom label");
        config.loadFromConfiguration(document);
        assertEquals("[second] first / second", MessageConfig.codeText(KEY, "first", "second"));
        assertEquals("custom label", RiptideLevelType.MATH.displayName());
        document.set(KEY, null);
        document.set("games.RiptideRush.level-type.math.name", null);
        config.loadFromConfiguration(document);
        assertEquals(defaults().getString(KEY), MessageConfig.codeText(KEY));
        assertEquals(
                defaults().getString("games.RiptideRush.level-type.math.name"),
                RiptideLevelType.MATH.displayName());
    }
}

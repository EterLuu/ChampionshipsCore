package ink.ziip.championshipscore.integration;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.GuiConfigFixture;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelTemplate;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideLevelType;
import ink.ziip.championshipscore.support.BundledYaml;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

class GameLanguageIntegrationTest {
    @Test
    void bundledGuiHasValidStructureAndEveryLiteralTextReference() throws Exception {
        var gui = resource("gui.yml");
        assertEquals(List.of(), GuiConfigFixture.validate(gui));
        var reference =
                Pattern.compile(
                        "GuiConfig\\.(text|component|line|lines)\\(\\s*\"([^\"]+)\"(?=\\s*[,\\)])");
        var errors = new ArrayList<String>();
        for (String module :
                java.util.List.of("core-spi", "core-runtime", "core-games", "core-plugin"))
            try (var sources = Files.walk(Path.of("..", module, "src/main/java"))) {
                for (var source :
                        sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                    var matcher = reference.matcher(Files.readString(source));
                    while (matcher.find()) {
                        String method = matcher.group(1), key = matcher.group(2);
                        boolean list = method.equals("line") || method.equals("lines");
                        if (!(list ? gui.isList(key) : gui.isString(key)))
                            errors.add(
                                    source.getFileName()
                                            + ": "
                                            + key
                                            + " must be a "
                                            + (list ? "list" : "string"));
                    }
                }
            }
        assertEquals(List.of(), errors);
    }

    @Test
    void dynamicCourseEditorCategoriesAndVariantsHaveConfiguredPresentation() {
        var gui = resource("gui.yml");
        String editor = "map-editor.games.riptide-rush.menus.course-editor.";
        for (String menu :
                List.of(
                        "category",
                        "entry",
                        "add",
                        "choice",
                        "delete",
                        "course",
                        "preview",
                        "placement",
                        "workshop",
                        "abandon")) assertTrue(gui.isString(editor + menu + ".title"), menu);
        for (String step : List.of("pass", "math", "stopped", "rhythm", "course")) {
            assertTrue(gui.isString(editor + "steps." + step + ".title"), step);
            assertFalse(gui.getStringList(editor + "steps." + step + ".lore").isEmpty(), step);
        }
        for (var type : RiptideLevelType.values()) {
            for (var variant : RiptideLevelTemplate.variants(type)) {
                String option =
                        editor
                                + "items.option-"
                                + variant.toLowerCase(Locale.ROOT).replace('_', '-');
                assertTrue(gui.isString(option + ".title"), option);
                assertTrue(gui.isList(option + ".lore"), option);
                assertTrue(gui.getBoolean(option + ".states.selected.glint"), option);
            }
        }
        for (int difficulty = 1; difficulty <= 3; difficulty++)
            assertTrue(
                    gui.getBoolean(
                            editor + "items.difficulty-" + difficulty + ".states.selected.glint"));
    }

    private static YamlConfiguration resource(String name) {
        return BundledYaml.load(name);
    }
}

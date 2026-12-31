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
    void messageDocumentsMatchTheirDeclaredConfigurationKeys() throws Exception {
        var declared = new HashSet<String>();
        for (var field :
                ink.ziip.championshipscore.core.config.ConfigurationFields.of(
                        MessageConfig.class)) {
            var option = field.getAnnotation(ConfigOption.class);
            if (option != null) declared.add(option.path());
        }

        var styles = resource("message.yml");
        String root = ink.ziip.championshipscore.core.presentation.display.WorldTextStyles.PATH;
        var keys = ink.ziip.championshipscore.core.presentation.display.TextDisplayStyle.KEYS;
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
                                ink.ziip.championshipscore.shared.presentation.PlayerTextFormat
                                                .PREFIX
                                        + key));
        var configured = new HashSet<>(leafKeys(resource("message.yml")));
        configured.remove("dont-edit-this.version");
        var theme = ink.ziip.championshipscore.shared.presentation.ThemePalette.DEFAULT;
        declared.add("brand");
        theme.palette().keySet().forEach(key -> declared.add("palette." + key));
        theme.prefixes().keySet().forEach(key -> declared.add("prefixes." + key));
        for (var game : ink.ziip.championshipscore.spi.game.GameTypeEnum.values()) {
            for (var field : GameDisplayCatalog.FIELDS)
                declared.add(
                        GameDisplayCatalog.ROOT + "." + game.configurationName() + "." + field);
        }
        assertTrue(configured.containsAll(declared));
        configured.removeAll(declared);
        var referenced = new HashSet<String>();
        var literal = java.util.regex.Pattern.compile("\"([a-zA-Z0-9_.-]+)\"");
        var lookup =
                java.util.regex.Pattern.compile(
                        "MessageConfig\\.(?:codeText|logText|legacyText|sidebarTemplate)\\(\\s*\"([^\"]+)\"");
        for (var module : List.of("core-runtime", "core-games", "core-plugin")) {
            try (var files =
                    java.nio.file.Files.walk(
                            java.nio.file.Path.of("..", module, "src/main/java"))) {
                for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String source = java.nio.file.Files.readString(file);
                    var direct = lookup.matcher(source);
                    while (direct.find())
                        assertTrue(
                                configured.contains(direct.group(1)), file + " " + direct.group(1));
                    var strings = literal.matcher(source);
                    while (strings.find()) {
                        String key = strings.group(1);
                        referenced.add(key);
                        if (file.toString().contains("/bingo/")
                                || file.toString().contains("/daily/")
                                || file.endsWith("WorldPresentationFactory.java"))
                            referenced.add(
                                    ink.ziip.championshipscore.core.presentation.bingo
                                            .MessageService.messagePath(key));
                        // Domain helpers accept a local key, including keys passed through enums.
                        if (file.toString().contains("/craftingfeast/")) {
                            referenced.add("games.CraftingFeast." + key);
                            if (file.endsWith("FeastCoach.java"))
                                referenced.add("games.CraftingFeast.tutorial." + key);
                        }
                        if (file.toString().contains("/iamnotarobot/"))
                            referenced.add("games.IAmNotARobot." + key);
                        if (file.toString().contains("/riptiderush/"))
                            referenced.add("games.RiptideRush.introduction." + key);
                    }
                }
            }
        }
        var generated = generatedKeys();
        generated.removeAll(configured);
        assertTrue(generated.isEmpty(), "Missing dynamic messages " + generated);
        configured.removeAll(generatedKeys());
        configured.removeAll(referenced);
        assertTrue(configured.isEmpty(), "Unreferenced message.yml paths " + configured);
    }

    /** Finite domains whose keys are assembled from enum names, zone IDs and suffixes. */
    private static Set<String> generatedKeys() {
        Set<String> keys = new HashSet<>();
        for (String task : List.of("serve", "cook", "failure", "delivery"))
            keys.add("games.CraftingFeast.tutorial.task." + task);
        for (String supply :
                List.of(
                        "sniper",
                        "whoaball-item",
                        "avalanche-item",
                        "ice-pick",
                        "snowman",
                        "ice-claw",
                        "speed-item",
                        "spawnfire",
                        "spawnfire-return",
                        "hot-shot")) keys.add("games.FrostbiteConquest." + supply + "-hint");
        for (String item :
                List.of(
                        "mushroom",
                        "chorus",
                        "pearl",
                        "horn",
                        "trident",
                        "vest",
                        "key",
                        "compass",
                        "smoke",
                        "bait",
                        "wind",
                        "decoy",
                        "slime",
                        "cobweb",
                        "clock",
                        "totem",
                        "skill-speed",
                        "skill-invisible",
                        "skill-darkness",
                        "skill-corruption",
                        "skill-reach",
                        "skill-clone")) {
            keys.add("games.HotyCodyDusky.items." + item);
            keys.add("games.HotyCodyDusky.items." + item + "-hint");
        }
        String bingo = "games.Bingo.";
        for (var trigger : ink.ziip.championshipscore.protocol.bingo.BingoEventTrigger.values())
            keys.add(
                    ink.ziip.championshipscore.core.presentation.bingo.MessageService.messagePath(
                            "task.event." + trigger.key()));
        for (var remix : ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix.values()) {
            if (remix == ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix.NONE) continue;
            for (var field : List.of("name", "description"))
                keys.add(
                        bingo
                                + "remix."
                                + remix.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-')
                                + "."
                                + field);
        }
        for (var field : List.of("name", "lore")) {
            for (var difficulty :
                    ink.ziip.championshipscore.protocol.bingo.BingoDifficulty.values())
                keys.add(
                        bingo
                                + "card-difficulty."
                                + difficulty.name().toLowerCase(java.util.Locale.ROOT)
                                + "."
                                + field);
            for (var mode : ink.ziip.championshipscore.protocol.bingo.rules.BingoMode.values())
                keys.add(
                        bingo
                                + "mode."
                                + mode.name().toLowerCase(java.util.Locale.ROOT)
                                + "."
                                + field);
            keys.add(bingo + "mode.random." + field);
        }
        for (var prefix : List.of("vote", "difficulty-vote", "lines-vote")) {
            for (var field : List.of("count", "hint", "picked"))
                keys.add(bingo + prefix + ".menu-" + field);
            if (!prefix.equals("lines-vote")) keys.add(bingo + prefix + ".menu-locked");
        }
        // These dictionaries are open-ended. Custom card packs supply their own family and event
        // IDs.
        var messages = resource("message.yml");
        for (var group :
                List.of(
                        "family",
                        "effect",
                        "event.death",
                        "event.label",
                        "event.reach-place",
                        "event.wear-family")) {
            var section = messages.getConfigurationSection(bingo + "task." + group);
            assertNotNull(section, group);
            for (var id : section.getKeys(false)) {
                assertTrue(section.isString(id), id);
                keys.add(section.getCurrentPath() + "." + id);
            }
        }
        String robot = "games.IAmNotARobot.";
        keys.add(robot + "entry");
        for (String room : List.of("warehouse", "slider", "joint", "park", "sprint")) {
            keys.add(robot + room);
            keys.add(robot + "approach-" + room);
        }
        for (String color : List.of("red", "orange", "yellow", "cyan", "pink", "black"))
            keys.add(robot + "park-" + color);
        for (String hall : List.of("a", "b", "c", "d")) {
            keys.add(robot + "slider-line-" + hall);
            keys.add(robot + "slider-place-" + hall);
        }
        String intro = "games.RiptideRush.introduction.";
        for (String stage :
                List.of(
                        "welcome",
                        "follow",
                        "pass",
                        "math",
                        "color",
                        "transfer",
                        "dodge",
                        "speed",
                        "rhythm",
                        "finish")) {
            keys.add(intro + stage);
            keys.add(intro + "stage." + stage + ".name");
            keys.add(intro + "stage." + stage + ".tip");
            if (!List.of("welcome", "transfer", "speed").contains(stage))
                keys.add(intro + "zone." + stage);
        }
        return keys;
    }

    @Test
    void bingoCatalogContainsAllVoteMenuTitlesAndLores() {
        var catalog = resource("message.yml");
        for (String menu : List.of("vote", "difficulty-vote", "lines-vote", "genesis"))
            assertFalse(
                    catalog.getString("games.Bingo." + menu + ".menu-title", "").isBlank(), menu);
        for (String mode : List.of("points", "domination", "quantity", "speedrun", "random"))
            assertFalse(catalog.getStringList("games.Bingo.mode." + mode + ".lore").isEmpty());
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

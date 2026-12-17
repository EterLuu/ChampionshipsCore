package ink.ziip.championshipscore.core.config.message;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(ConfigurationStateExtension.class)
class ConfiguredGameLabelsTest {
    @Test
    void catalogOverridesArePartialImmutableAndPublishedOnlyAfterValidation() throws Exception {
        var config = ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        var game = GameTypeEnum.CraftingFeast;
        var base = MessageConfig.gameDisplay(game);
        assertEquals("SMOKER", base.material());
        assertEquals("#ff6b26", base.color());
        String root = "catalog.games.CraftingFeast.";
        yaml.set(root + "material", "STONE");
        config.loadFromConfiguration(yaml);
        var snapshot = MessageConfig.gameCatalog();
        assertEquals(21, snapshot.entries().size());
        assertEquals("STONE", snapshot.get(game).material());
        assertEquals(base.name(), snapshot.get(game).name());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.entries().clear());
        for (var invalid :
                java.util.Map.of(
                                "name",
                                " ",
                                "english-name",
                                "",
                                "color",
                                "#123",
                                "material",
                                "WATER",
                                "category",
                                5,
                                "summary",
                                false)
                        .entrySet()) {
            var bad = new org.bukkit.configuration.file.YamlConfiguration();
            bad.set(root + invalid.getKey(), invalid.getValue());
            assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(bad));
            assertSame(snapshot, MessageConfig.gameCatalog());
        }
        for (String material : java.util.List.of("AIR", "NO_SUCH_MATERIAL")) {
            yaml.set(root + "material", material);
            assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(yaml));
        }
        yaml.set(root + "material", null);
        config.loadFromConfiguration(yaml);
        assertEquals(base, MessageConfig.gameDisplay(game));
        yaml.set("catalog.games.craftingfeast.name", "wrong key");
        assertThrows(IllegalArgumentException.class, () -> config.loadFromConfiguration(yaml));
    }

    @Test
    void reloadUpdatesExistingGameAndStageLabels() throws Exception {
        var config = ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var document = new org.bukkit.configuration.file.YamlConfiguration();
        document.set("catalog.games.Bingo.name", "first");
        document.set("catalog.games.Bingo.english-name", "English");
        document.set("server.area-status.waiting", "ready");
        config.loadFromConfiguration(document);
        assertEquals("first", GameTypeEnum.Bingo.toString());
        assertEquals("English", GameTypeEnum.Bingo.englishName());
        assertEquals("ready", GameStageEnum.WAITING.toString());
        document.set("catalog.games.Bingo.name", "second");
        document.set("catalog.games.Bingo.english-name", null);
        document.set("server.area-status.waiting", "queue");
        config.loadFromConfiguration(document);
        assertEquals("second", GameTypeEnum.Bingo.toString());
        assertEquals("Bingo", GameTypeEnum.Bingo.englishName());
        assertEquals("queue", GameStageEnum.WAITING.toString());
    }
}

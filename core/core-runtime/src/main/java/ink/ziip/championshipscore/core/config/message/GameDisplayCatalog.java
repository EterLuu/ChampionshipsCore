package ink.ziip.championshipscore.core.config.message;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemType;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Validated display metadata shared by game labels and menus. */
public final class GameDisplayCatalog {
    static final String ROOT = "catalog.games";
    static final Set<String> FIELDS =
            Set.of("name", "english-name", "material", "color", "category", "summary");
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    public record Entry(
            String name,
            String englishName,
            String material,
            String color,
            String category,
            String summary) {}

    private final Map<GameTypeEnum, Entry> entries;

    private GameDisplayCatalog(Map<GameTypeEnum, Entry> entries) {
        this.entries = Map.copyOf(entries);
    }

    public Entry get(GameTypeEnum game) {
        return entries.get(game);
    }

    public Map<GameTypeEnum, Entry> entries() {
        return entries;
    }

    static GameDisplayCatalog read(ConfigurationSection document, ConfigurationSection defaults) {
        var entries = new EnumMap<GameTypeEnum, Entry>(GameTypeEnum.class);
        for (String path : java.util.List.of("catalog", ROOT)) {
            if (document.isSet(path) && !document.isConfigurationSection(path))
                throw new IllegalArgumentException(path + " must be a section");
        }
        var overrides = document.getConfigurationSection(ROOT);
        if (overrides != null) {
            for (String key : overrides.getKeys(false)) {
                var game = GameTypeEnum.fromCommand(key);
                if (game == null
                        || !game.configurationName().equals(key)
                        || !overrides.isConfigurationSection(key))
                    throw new IllegalArgumentException("Invalid game section " + ROOT + "." + key);
            }
        }
        for (var game : GameTypeEnum.values()) {
            String path = ROOT + "." + game.configurationName() + ".";
            var values = new java.util.HashMap<String, String>();
            for (String field : FIELDS) {
                String key = path + field;
                Object value = (document.isSet(key) ? document : defaults).get(key);
                if (!(value instanceof String text) || (field.endsWith("name") && text.isBlank()))
                    throw new IllegalArgumentException("Invalid text at " + key);
                values.put(field, text);
            }
            String material = values.get("material");
            try {
                // ItemType exposes the item registry constants without requiring a running server.
                Material.valueOf(material);
                if (material.equals("AIR")
                        || !ItemType.class.isAssignableFrom(
                                ItemType.class.getField(material).getType()))
                    throw new IllegalArgumentException(material);
            } catch (NoSuchFieldException | IllegalArgumentException invalid) {
                throw new IllegalArgumentException(
                        path + "material must be an item material: " + material, invalid);
            }
            if (!HEX.matcher(values.get("color")).matches())
                throw new IllegalArgumentException(path + "color must be #RRGGBB");
            entries.put(
                    game,
                    new Entry(
                            values.get("name"),
                            values.get("english-name"),
                            material,
                            values.get("color"),
                            values.get("category"),
                            values.get("summary")));
        }
        return new GameDisplayCatalog(entries);
    }
}

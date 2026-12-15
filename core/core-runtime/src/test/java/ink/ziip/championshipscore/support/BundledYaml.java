package ink.ziip.championshipscore.support;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Resolve defaults from the same runtime and games artifacts as the plugin. */
public final class BundledYaml {
    private BundledYaml() {}

    public static void settings(BaseGameConfig config, java.util.Map<String, Object> overrides)
            throws ReflectiveOperationException {
        var document = load("games.yml");
        overrides.forEach((path, value) -> document.set("games." + path, value));
        TestObjects.set(config, "matchSettings", GamesConfig.parse(document));
    }

    public static YamlConfiguration load(String name) {
        try (var input =
                        Objects.requireNonNull(
                                BundledYaml.class.getResourceAsStream("/" + name), name);
                var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}

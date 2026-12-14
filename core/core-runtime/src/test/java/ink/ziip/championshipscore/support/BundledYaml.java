package ink.ziip.championshipscore.support;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Resolve defaults from the same runtime and games artifacts as the plugin. */
public final class BundledYaml {
    private BundledYaml() {}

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

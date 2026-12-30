package ink.ziip.championshipscore.games.riptiderush.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.ConfigurationValueReader;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;

import lombok.Getter;

import org.bukkit.World;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;

public final class RiptideIntroductionConfig extends BaseConfigurationFile {
    @Getter
    @ConfigOption(path = "enabled")
    private boolean enabled;

    @Getter
    @ConfigOption(path = "spawn")
    private ConfiguredLocation spawn;

    @ConfigOption(path = "bounds.min")
    private Vector min;

    @ConfigOption(path = "bounds.max")
    private Vector max;

    public RiptideIntroductionConfig(RuntimePlugin plugin, Path file, World world)
            throws IOException {
        super(plugin);
        configurationPath = file;
        configuration = MapTemplateStore.readYaml(file);
        var errors = new LinkedHashSet<String>();
        if (!Integer.valueOf(getLatestVersion())
                .equals(configuration.get("dont-edit-this.version")))
            errors.add("dont-edit-this.version");
        var values = new LinkedHashMap<Field, Object>();
        for (var field : getConfigFields()) {
            String key = field.getAnnotation(ConfigOption.class).path();
            try {
                Object value = ConfigurationValueReader.read(configuration, key, field);
                if (value == null) errors.add(key);
                else values.put(field, value);
            } catch (IllegalArgumentException invalid) {
                errors.add(key);
            }
        }
        publishValues(values);
        if (spawn != null && spawn.world() != null) errors.add("spawn");
        if (min != null && !block(min)) errors.add("bounds.min");
        if (max != null && !block(max)) errors.add("bounds.max");
        if (min != null && max != null) {
            if (!min.equals(Vector.getMinimum(min, max))) errors.add("bounds");
            else if (spawn != null && !bounds().contains(spawn.toVector())) errors.add("spawn");
            if (world != null && !fits(world)) errors.add("bounds");
        }
        if (!errors.isEmpty()) throw new IOException(String.join(", ", errors));
    }

    private static boolean block(Vector corner) {
        return corner.getX() == corner.getBlockX()
                && corner.getY() == corner.getBlockY()
                && corner.getZ() == corner.getBlockZ();
    }

    public boolean fits(World world) {
        return min.getBlockY() >= world.getMinHeight() && max.getBlockY() < world.getMaxHeight();
    }

    /** Bukkit boxes exclude the upper face. */
    public BoundingBox bounds() {
        return BoundingBox.of(min, max.clone().add(new Vector(1, 1, 1)));
    }

    @Override
    public String getFileName() {
        return configurationPath.toString();
    }

    @Override
    public String getResourceName() {
        return "riptiderush/_introduction/map.yml";
    }

    @Override
    public int getLatestVersion() {
        return 2;
    }
}

package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public record MapTemplateManifest(
        int schemaVersion,
        GameTypeEnum game,
        String map,
        TemplateConsumptionMode consumptionMode,
        World.Environment environment,
        int currentRevision,
        int previousRevision,
        long publishedAt,
        int baseRegionX,
        int baseRegionZ,
        @Nullable Bounds bounds,
        TemplateWorldFormat world) {

    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public Bounds {
            if (minX > maxX || minY > maxY || minZ > maxZ)
                throw new IllegalArgumentException("Inverted bounds");
        }
    }

    public MapTemplateManifest {
        new MapTemplateId(game, map);
        Objects.requireNonNull(consumptionMode);
        Objects.requireNonNull(environment);
        Objects.requireNonNull(world);
        if (schemaVersion != 2 || currentRevision < 0 || previousRevision < 0)
            throw new IllegalArgumentException("Invalid schema or revision");
    }

    MapTemplateManifest withIdentity(MapTemplateId id, int previous) {
        return new MapTemplateManifest(
                schemaVersion,
                id.game(),
                id.map(),
                consumptionMode,
                environment,
                currentRevision,
                previous,
                publishedAt,
                baseRegionX,
                baseRegionZ,
                bounds,
                world);
    }

    YamlConfiguration yaml() {
        var yaml = new YamlConfiguration();
        yaml.set(ConfigUpgrade.VERSION, schemaVersion);
        world.write(yaml);
        yaml.set("game", game.name());
        yaml.set("map", map);
        yaml.set("consumption-mode", consumptionMode.name());
        yaml.set("environment", environment.name());
        yaml.set("current-revision", currentRevision);
        yaml.set("previous-revision", previousRevision);
        yaml.set("published-at", publishedAt);
        yaml.set("base-region-x", baseRegionX);
        yaml.set("base-region-z", baseRegionZ);
        if (bounds != null) {
            yaml.set("bounds.min-x", bounds.minX);
            yaml.set("bounds.min-y", bounds.minY);
            yaml.set("bounds.min-z", bounds.minZ);
            yaml.set("bounds.max-x", bounds.maxX);
            yaml.set("bounds.max-y", bounds.maxY);
            yaml.set("bounds.max-z", bounds.maxZ);
        }
        return yaml;
    }

    static MapTemplateManifest parse(YamlConfiguration yaml) {
        ConfigUpgrade.upgrade(
                yaml.get(ConfigUpgrade.VERSION),
                2,
                version -> yaml.set(ConfigUpgrade.VERSION, version));
        var world = TemplateWorldFormat.parse(yaml);
        Bounds bounds =
                yaml.isConfigurationSection("bounds")
                        ? new Bounds(
                                yaml.getInt("bounds.min-x"),
                                yaml.getInt("bounds.min-y"),
                                yaml.getInt("bounds.min-z"),
                                yaml.getInt("bounds.max-x"),
                                yaml.getInt("bounds.max-y"),
                                yaml.getInt("bounds.max-z"))
                        : null;
        return new MapTemplateManifest(
                yaml.getInt(ConfigUpgrade.VERSION),
                GameTypeEnum.fromStored(yaml.getString("game", "")),
                yaml.getString("map"),
                TemplateConsumptionMode.valueOf(yaml.getString("consumption-mode")),
                World.Environment.valueOf(yaml.getString("environment")),
                yaml.getInt("current-revision", -1),
                yaml.getInt("previous-revision", -1),
                yaml.getLong("published-at"),
                yaml.getInt("base-region-x"),
                yaml.getInt("base-region-z"),
                bounds,
                world);
    }
}

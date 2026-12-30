package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.shared.config.ConfigUpgrade;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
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
        @Nullable BlockBox bounds,
        TemplateWorldFormat world) {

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
            var min = bounds.min();
            var max = bounds.max();
            yaml.set("bounds.min-x", min.getBlockX());
            yaml.set("bounds.min-y", min.getBlockY());
            yaml.set("bounds.min-z", min.getBlockZ());
            yaml.set("bounds.max-x", max.getBlockX());
            yaml.set("bounds.max-y", max.getBlockY());
            yaml.set("bounds.max-z", max.getBlockZ());
        }
        return yaml;
    }

    static MapTemplateManifest parse(YamlConfiguration yaml) {
        ConfigUpgrade.upgrade(
                yaml.get(ConfigUpgrade.VERSION),
                2,
                version -> yaml.set(ConfigUpgrade.VERSION, version));
        var world = TemplateWorldFormat.parse(yaml);
        BlockBox bounds =
                yaml.isConfigurationSection("bounds")
                        ? new BlockBox(
                                new Vector(
                                        yaml.getInt("bounds.min-x"),
                                        yaml.getInt("bounds.min-y"),
                                        yaml.getInt("bounds.min-z")),
                                new Vector(
                                        yaml.getInt("bounds.max-x"),
                                        yaml.getInt("bounds.max-y"),
                                        yaml.getInt("bounds.max-z")))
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

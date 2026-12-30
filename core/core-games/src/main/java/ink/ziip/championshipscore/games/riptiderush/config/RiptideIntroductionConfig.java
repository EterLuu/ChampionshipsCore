package ink.ziip.championshipscore.games.riptiderush.config;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.core.game.config.MapSettings;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGeometry;

import org.bukkit.World;

import java.io.IOException;
import java.nio.file.Path;

public record RiptideIntroductionConfig(
        boolean enabled, ConfiguredLocation spawn, BlockBox bounds) {
    public static RiptideIntroductionConfig read(Path file, World world) throws IOException {
        var settings = new MapSettings(MapTemplateStore.readYaml(file));
        if (!Integer.valueOf(2).equals(settings.integer("dont-edit-this.version")))
            settings.reject("dont-edit-this.version");
        var enabled = settings.flag("enabled");
        var spawn = settings.point("spawn");
        var bounds = settings.box("bounds");
        if (spawn != null) {
            if (spawn.world() != null || bounds != null && !bounds.contains(spawn.toVector()))
                settings.reject("spawn");
            if (!RiptideCourseGeometry.cardinalYaw(spawn.yaw())) settings.reject("spawn.yaw");
            if (spawn.pitch() != 0) settings.reject("spawn.pitch");
        }
        if (bounds != null) {
            if (!BlockBox.integral(bounds.min())) settings.reject("bounds.min");
            if (!BlockBox.integral(bounds.max())) settings.reject("bounds.max");
            if (world != null && !fits(bounds, world)) settings.reject("bounds");
        }
        var errors = settings.rejectedKeys();
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join(", ", errors));
        return new RiptideIntroductionConfig(enabled, spawn, bounds);
    }

    public static boolean fits(BlockBox bounds, World world) {
        return bounds.min().getBlockY() >= world.getMinHeight()
                && bounds.max().getBlockY() < world.getMaxHeight();
    }
}

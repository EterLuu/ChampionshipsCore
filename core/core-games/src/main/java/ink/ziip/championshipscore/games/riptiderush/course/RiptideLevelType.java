package ink.ziip.championshipscore.games.riptiderush.course;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Semantic level categories. Visual pass obstacles are generator details, not persisted game rules.
 */
public enum RiptideLevelType {
    MATH(
            "games.RiptideRush.level-type.math.name",
            "games.RiptideRush.level-type.math.description",
            Material.RED_CONCRETE),
    PASS(
            "games.RiptideRush.level-type.pass.name",
            "games.RiptideRush.level-type.pass.description",
            Material.IRON_BARS),
    COLOR_FLOOR(
            "games.RiptideRush.level-type.color-floor.name",
            "games.RiptideRush.level-type.color-floor.description",
            Material.LIME_CONCRETE),
    DODGE(
            "games.RiptideRush.level-type.dodge.name",
            "games.RiptideRush.level-type.dodge.description",
            Material.SWEET_BERRIES),
    RHYTHM(
            "games.RiptideRush.level-type.rhythm.name",
            "games.RiptideRush.level-type.rhythm.description",
            Material.IRON_TRAPDOOR);

    private final String displayName;
    private final String description;
    private final Material icon;

    RiptideLevelType(String displayName, String description, Material icon) {
        this.displayName = displayName;
        this.description = description;
        this.icon = icon;
    }

    public @NotNull String displayName() {
        return MessageConfig.codeText(displayName);
    }

    public @NotNull String description() {
        return MessageConfig.codeText(description);
    }

    public @NotNull Material icon() {
        return icon;
    }

    public static @NotNull RiptideLevelType parse(String raw) {
        if (raw == null) throw new IllegalArgumentException("level type is missing");
        return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}

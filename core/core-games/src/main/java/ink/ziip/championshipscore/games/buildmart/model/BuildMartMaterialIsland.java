package ink.ziip.championshipscore.games.buildmart.model;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Stable display/classification order for the 24 physical resource islands in Build Mart. */
public enum BuildMartMaterialIsland {
    WHITE(
            "white",
            MessageConfig.codeText("games.BuildMart.material-island.white"),
            Material.WHITE_WOOL),
    ORANGE(
            "orange",
            MessageConfig.codeText("games.BuildMart.material-island.orange"),
            Material.ORANGE_WOOL),
    MAGENTA(
            "magenta",
            MessageConfig.codeText("games.BuildMart.material-island.magenta"),
            Material.MAGENTA_WOOL),
    LIGHT_BLUE(
            "light-blue",
            MessageConfig.codeText("games.BuildMart.material-island.light-blue"),
            Material.LIGHT_BLUE_WOOL),
    YELLOW(
            "yellow",
            MessageConfig.codeText("games.BuildMart.material-island.yellow"),
            Material.YELLOW_WOOL),
    LIME(
            "lime",
            MessageConfig.codeText("games.BuildMart.material-island.lime"),
            Material.LIME_WOOL),
    PINK(
            "pink",
            MessageConfig.codeText("games.BuildMart.material-island.pink"),
            Material.PINK_WOOL),
    GRAY(
            "gray",
            MessageConfig.codeText("games.BuildMart.material-island.gray"),
            Material.GRAY_WOOL),
    LIGHT_GRAY(
            "light-gray",
            MessageConfig.codeText("games.BuildMart.material-island.light-gray"),
            Material.LIGHT_GRAY_WOOL),
    CYAN(
            "cyan",
            MessageConfig.codeText("games.BuildMart.material-island.cyan"),
            Material.CYAN_WOOL),
    PURPLE(
            "purple",
            MessageConfig.codeText("games.BuildMart.material-island.purple"),
            Material.PURPLE_WOOL),
    BLUE(
            "blue",
            MessageConfig.codeText("games.BuildMart.material-island.blue"),
            Material.BLUE_WOOL),
    BROWN(
            "brown",
            MessageConfig.codeText("games.BuildMart.material-island.brown"),
            Material.BROWN_WOOL),
    GREEN(
            "green",
            MessageConfig.codeText("games.BuildMart.material-island.green"),
            Material.GREEN_WOOL),
    RED("red", MessageConfig.codeText("games.BuildMart.material-island.red"), Material.RED_WOOL),
    BLACK(
            "black",
            MessageConfig.codeText("games.BuildMart.material-island.black"),
            Material.BLACK_WOOL),

    PLANTS(
            "plants",
            MessageConfig.codeText("games.BuildMart.material-island.plants"),
            Material.FLOWERING_AZALEA),
    NETHER(
            "nether",
            MessageConfig.codeText("games.BuildMart.material-island.nether"),
            Material.NETHERRACK),
    TREES(
            "trees",
            MessageConfig.codeText("games.BuildMart.material-island.trees"),
            Material.OAK_LOG),
    BRICKS(
            "bricks",
            MessageConfig.codeText("games.BuildMart.material-island.bricks"),
            Material.BRICKS),
    STONE("stone", MessageConfig.codeText("games.BuildMart.material-island.stone"), Material.STONE),
    MINERALS(
            "minerals",
            MessageConfig.codeText("games.BuildMart.material-island.minerals"),
            Material.DIAMOND_ORE),
    SAND_GRAVEL(
            "sand-gravel",
            MessageConfig.codeText("games.BuildMart.material-island.sand-gravel"),
            Material.SAND),
    COPPER(
            "copper",
            MessageConfig.codeText("games.BuildMart.material-island.copper"),
            Material.COPPER_BLOCK);

    private final String id;
    private final String displayName;
    private final Material icon;

    BuildMartMaterialIsland(
            @NotNull String id, @NotNull String displayName, @NotNull Material icon) {
        this.id = id;
        this.displayName = displayName;
        this.icon = icon;
    }

    public @NotNull String id() {
        return id;
    }

    public @NotNull String titleKey() {
        return "map-editor.games.BuildMart.menus.material-zones.items.island.states."
                + id
                + ".title";
    }

    public @NotNull String displayName() {
        return GuiConfig.text(titleKey());
    }

    public @NotNull Material icon() {
        return icon;
    }

    public static @Nullable BuildMartMaterialIsland byId(@Nullable String id) {
        if (id == null) return null;
        for (BuildMartMaterialIsland island : values()) {
            if (island.id.equalsIgnoreCase(id)) return island;
        }
        return null;
    }
}

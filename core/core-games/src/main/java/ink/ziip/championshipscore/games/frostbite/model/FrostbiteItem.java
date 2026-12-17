package ink.ziip.championshipscore.games.frostbite.model;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.Material;

/** Arena power-ups. */
public enum FrostbiteItem {
    AVALANCHE(
            Material.SNOWBALL,
            "games.FrostbiteFrenzy.items.avalanche-1",
            "games.FrostbiteFrenzy.items.avalanche-2"),
    AXE(
            Material.IRON_AXE,
            "games.FrostbiteFrenzy.items.axe-1",
            "games.FrostbiteFrenzy.items.axe-2"),
    BLAZE(
            Material.CAMPFIRE,
            "games.FrostbiteFrenzy.items.blaze-1",
            "games.FrostbiteFrenzy.items.blaze-2"),
    BOW(Material.BOW, "games.FrostbiteFrenzy.items.bow-1", "games.FrostbiteFrenzy.items.bow-2"),
    BEACON(
            Material.MAGMA_BLOCK,
            "games.FrostbiteFrenzy.items.beacon-1",
            "games.FrostbiteFrenzy.items.beacon-2"),
    EXPLOSION(
            Material.TNT,
            "games.FrostbiteFrenzy.items.explosion-1",
            "games.FrostbiteFrenzy.items.explosion-2"),
    GLOW(
            Material.GLOW_INK_SAC,
            "games.FrostbiteFrenzy.items.glow-1",
            "games.FrostbiteFrenzy.items.glow-2"),
    HOT_ROD(
            Material.BLAZE_ROD,
            "games.FrostbiteFrenzy.items.hot-rod-1",
            "games.FrostbiteFrenzy.items.hot-rod-2"),
    ICICLE(
            Material.PRISMARINE_SHARD,
            "games.FrostbiteFrenzy.items.icicle-1",
            "games.FrostbiteFrenzy.items.icicle-2"),
    INVIS(
            Material.FERMENTED_SPIDER_EYE,
            "games.FrostbiteFrenzy.items.invis-1",
            "games.FrostbiteFrenzy.items.invis-2"),
    MYSTERY(
            Material.ENDER_CHEST,
            "games.FrostbiteFrenzy.items.mystery-1",
            "games.FrostbiteFrenzy.items.mystery-2"),
    PHOENIX(
            Material.TOTEM_OF_UNDYING,
            "games.FrostbiteFrenzy.items.phoenix-1",
            "games.FrostbiteFrenzy.items.phoenix-2"),
    SPEED(
            Material.SUGAR,
            "games.FrostbiteFrenzy.items.speed-1",
            "games.FrostbiteFrenzy.items.speed-2"),
    FROST_TRAP(
            Material.BLUE_ICE,
            "games.FrostbiteFrenzy.items.frost-trap-1",
            "games.FrostbiteFrenzy.items.frost-trap-2"),
    WHOABALL(
            Material.SNOWBALL,
            "games.FrostbiteFrenzy.items.whoaball-1",
            "games.FrostbiteFrenzy.items.whoaball-2");
    public final Material material;
    private final String title;
    private final String description;

    public String title() {
        return MessageConfig.codeText(title);
    }

    public String description() {
        return MessageConfig.codeText(description);
    }

    FrostbiteItem(Material material, String title, String description) {
        this.material = material;
        this.title = title;
        this.description = description;
    }
}

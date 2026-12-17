package ink.ziip.championshipscore.games.frostbite.model;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.Material;

/** Arena power-ups. */
public enum FrostbiteItem {
    AVALANCHE(
            Material.SNOWBALL,
            "games.FrostbiteFrenzy.item-fallbacks.avalanche.title",
            "games.FrostbiteFrenzy.item-fallbacks.avalanche.description"),
    AXE(
            Material.IRON_AXE,
            "games.FrostbiteFrenzy.item-fallbacks.axe.title",
            "games.FrostbiteFrenzy.item-fallbacks.axe.description"),
    BLAZE(
            Material.CAMPFIRE,
            "games.FrostbiteFrenzy.item-fallbacks.blaze.title",
            "games.FrostbiteFrenzy.item-fallbacks.blaze.description"),
    BOW(
            Material.BOW,
            "games.FrostbiteFrenzy.item-fallbacks.bow.title",
            "games.FrostbiteFrenzy.item-fallbacks.bow.description"),
    BEACON(
            Material.MAGMA_BLOCK,
            "games.FrostbiteFrenzy.item-fallbacks.beacon.title",
            "games.FrostbiteFrenzy.item-fallbacks.beacon.description"),
    EXPLOSION(
            Material.TNT,
            "games.FrostbiteFrenzy.item-fallbacks.explosion.title",
            "games.FrostbiteFrenzy.item-fallbacks.explosion.description"),
    GLOW(
            Material.GLOW_INK_SAC,
            "games.FrostbiteFrenzy.item-fallbacks.glow.title",
            "games.FrostbiteFrenzy.item-fallbacks.glow.description"),
    HOT_ROD(
            Material.BLAZE_ROD,
            "games.FrostbiteFrenzy.item-fallbacks.hot-rod.title",
            "games.FrostbiteFrenzy.item-fallbacks.hot-rod.description"),
    ICICLE(
            Material.PRISMARINE_SHARD,
            "games.FrostbiteFrenzy.item-fallbacks.icicle.title",
            "games.FrostbiteFrenzy.item-fallbacks.icicle.description"),
    INVIS(
            Material.FERMENTED_SPIDER_EYE,
            "games.FrostbiteFrenzy.item-fallbacks.invis.title",
            "games.FrostbiteFrenzy.item-fallbacks.invis.description"),
    MYSTERY(
            Material.ENDER_CHEST,
            "games.FrostbiteFrenzy.item-fallbacks.mystery.title",
            "games.FrostbiteFrenzy.item-fallbacks.mystery.description"),
    PHOENIX(
            Material.TOTEM_OF_UNDYING,
            "games.FrostbiteFrenzy.item-fallbacks.phoenix.title",
            "games.FrostbiteFrenzy.item-fallbacks.phoenix.description"),
    SPEED(
            Material.SUGAR,
            "games.FrostbiteFrenzy.item-fallbacks.speed.title",
            "games.FrostbiteFrenzy.item-fallbacks.speed.description"),
    FROST_TRAP(
            Material.BLUE_ICE,
            "games.FrostbiteFrenzy.item-fallbacks.frost-trap.title",
            "games.FrostbiteFrenzy.item-fallbacks.frost-trap.description"),
    WHOABALL(
            Material.SNOWBALL,
            "games.FrostbiteFrenzy.item-fallbacks.whoaball.title",
            "games.FrostbiteFrenzy.item-fallbacks.whoaball.description");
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

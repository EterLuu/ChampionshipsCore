package ink.ziip.championshipscore.games.frostbite.model;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.Material;

/** Arena power-ups. */
public enum FrostbiteItem {
    AVALANCHE(
            Material.SNOWBALL,
            "games.FrostbiteShowdown.item-fallbacks.avalanche.title",
            "games.FrostbiteShowdown.item-fallbacks.avalanche.description"),
    AXE(
            Material.IRON_AXE,
            "games.FrostbiteShowdown.item-fallbacks.axe.title",
            "games.FrostbiteShowdown.item-fallbacks.axe.description"),
    BLAZE(
            Material.CAMPFIRE,
            "games.FrostbiteShowdown.item-fallbacks.blaze.title",
            "games.FrostbiteShowdown.item-fallbacks.blaze.description"),
    BOW(
            Material.BOW,
            "games.FrostbiteShowdown.item-fallbacks.bow.title",
            "games.FrostbiteShowdown.item-fallbacks.bow.description"),
    BEACON(
            Material.MAGMA_BLOCK,
            "games.FrostbiteShowdown.item-fallbacks.beacon.title",
            "games.FrostbiteShowdown.item-fallbacks.beacon.description"),
    EXPLOSION(
            Material.TNT,
            "games.FrostbiteShowdown.item-fallbacks.explosion.title",
            "games.FrostbiteShowdown.item-fallbacks.explosion.description"),
    GLOW(
            Material.GLOW_INK_SAC,
            "games.FrostbiteShowdown.item-fallbacks.glow.title",
            "games.FrostbiteShowdown.item-fallbacks.glow.description"),
    HOT_ROD(
            Material.BLAZE_ROD,
            "games.FrostbiteShowdown.item-fallbacks.hot-rod.title",
            "games.FrostbiteShowdown.item-fallbacks.hot-rod.description"),
    ICICLE(
            Material.PRISMARINE_SHARD,
            "games.FrostbiteShowdown.item-fallbacks.icicle.title",
            "games.FrostbiteShowdown.item-fallbacks.icicle.description"),
    INVIS(
            Material.FERMENTED_SPIDER_EYE,
            "games.FrostbiteShowdown.item-fallbacks.invis.title",
            "games.FrostbiteShowdown.item-fallbacks.invis.description"),
    MYSTERY(
            Material.ENDER_CHEST,
            "games.FrostbiteShowdown.item-fallbacks.mystery.title",
            "games.FrostbiteShowdown.item-fallbacks.mystery.description"),
    PHOENIX(
            Material.TOTEM_OF_UNDYING,
            "games.FrostbiteShowdown.item-fallbacks.phoenix.title",
            "games.FrostbiteShowdown.item-fallbacks.phoenix.description"),
    SPEED(
            Material.SUGAR,
            "games.FrostbiteShowdown.item-fallbacks.speed.title",
            "games.FrostbiteShowdown.item-fallbacks.speed.description"),
    FROST_TRAP(
            Material.BLUE_ICE,
            "games.FrostbiteShowdown.item-fallbacks.frost-trap.title",
            "games.FrostbiteShowdown.item-fallbacks.frost-trap.description"),
    WHOABALL(
            Material.SNOWBALL,
            "games.FrostbiteShowdown.item-fallbacks.whoaball.title",
            "games.FrostbiteShowdown.item-fallbacks.whoaball.description");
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

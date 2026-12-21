package ink.ziip.championshipscore.games.frostbiteconquest.model;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.Material;

public enum ConquestSupply {
    SNIPER(Material.BOW, 0, false, true, "games.FrostbiteConquest.sniper"),
    WHOABALL(Material.SNOWBALL, 0, false, true, "games.FrostbiteConquest.whoaball-item"),
    AVALANCHE(
            Material.PRISMARINE_CRYSTALS, 0, false, true, "games.FrostbiteConquest.avalanche-item"),
    ICE_PICK(Material.IRON_AXE, 0, true, true, "games.FrostbiteConquest.ice-pick"),
    SNOWMAN(Material.SNOW_BLOCK, 0, false, true, "games.FrostbiteConquest.snowman"),

    ICE_CLAW(Material.PRISMARINE_SHARD, 1, false, true, "games.FrostbiteConquest.ice-claw"),
    SPEED(Material.FEATHER, 1, false, true, "games.FrostbiteConquest.speed-item"),
    HOT_SHOT(Material.CROSSBOW, 1, false, true, "games.FrostbiteConquest.hot-shot"),
    SPAWNFIRE(Material.CAMPFIRE, 1, true, true, "games.FrostbiteConquest.spawnfire"),
    EMBER(
            Material.BLAZE_POWDER,
            1,
            true,
            true,
            "games.FrostbiteConquest.ember-title",
            "games.FrostbiteConquest.ember-hint"),
    SPAWNFIRE_RETURN(
            Material.MAGMA_CREAM, 1, false, false, "games.FrostbiteConquest.spawnfire-return");

    public final Material material;
    public final int slot;
    public final boolean tactical;
    public final boolean collectible;
    private final String titleKey;
    private final String hintKey;

    ConquestSupply(
            Material material, int slot, boolean tactical, boolean collectible, String baseKey) {
        this(material, slot, tactical, collectible, baseKey, baseKey + "-hint");
    }

    ConquestSupply(
            Material material,
            int slot,
            boolean tactical,
            boolean collectible,
            String titleKey,
            String hintKey) {
        this.material = material;
        this.slot = slot;
        this.tactical = tactical;
        this.collectible = collectible;
        this.titleKey = titleKey;
        this.hintKey = hintKey;
    }

    public String title() {
        return MessageConfig.codeText(titleKey);
    }

    public String hint() {
        return MessageConfig.codeText(hintKey);
    }
}

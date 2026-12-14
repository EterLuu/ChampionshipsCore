package ink.ziip.championshipscore.api.game.frostbiteconquest.model;

import ink.ziip.championshipscore.api.game.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.api.game.frostbite.presentation.FrostbiteItemPresentation;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import org.bukkit.Material;

public enum ConquestSupply {
    ICE_BOW(FrostbiteItem.BOW),
    SPEED(FrostbiteItem.SPEED),
    WHOABALL(FrostbiteItem.WHOABALL),
    EMBER(FrostbiteItem.PHOENIX),
    MYSTERY(FrostbiteItem.MYSTERY),
    HOT_ROD(FrostbiteItem.HOT_ROD),
    HOT_SHOT(Material.CROSSBOW, "conquest.hot-shot"),
    PHOENIX(Material.ECHO_SHARD, "conquest.phoenix"),
    SCOUT(Material.GLOW_INK_SAC, "conquest.scout"),
    DECOY(Material.ARMOR_STAND, "conquest.decoy");

    public final Material material;
    private final String key;
    private final FrostbiteItem shared;

    ConquestSupply(FrostbiteItem shared) {
        this.shared = shared;
        this.material = shared.material;
        this.key = null;
    }

    public String title() {
        return shared == null
                ? MessageConfig.codeText(key)
                : FrostbiteItemPresentation.itemTitle(shared);
    }

    public String hint() {
        if (this == EMBER) return MessageConfig.codeText("conquest.ember-hint");
        if (this == HOT_ROD) return MessageConfig.codeText("conquest.hot-rod-hint");
        return shared == null
                ? MessageConfig.codeText(key + "-hint")
                : FrostbiteItemPresentation.itemDescription(shared);
    }

    ConquestSupply(Material material, String key) {
        this.material = material;
        this.key = key;
        this.shared = null;
    }
}

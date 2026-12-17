package ink.ziip.championshipscore.games.frostbiteconquest.model;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.games.frostbite.presentation.FrostbiteItemPresentation;

import org.bukkit.Material;

public enum ConquestSupply {
    ICE_BOW(FrostbiteItem.BOW),
    SPEED(FrostbiteItem.SPEED),
    WHOABALL(FrostbiteItem.WHOABALL),
    EMBER(FrostbiteItem.PHOENIX),
    MYSTERY(FrostbiteItem.MYSTERY),
    HOT_ROD(FrostbiteItem.HOT_ROD),
    HOT_SHOT(Material.CROSSBOW, "games.FrostbiteConquest.hot-shot"),
    PHOENIX(Material.ECHO_SHARD, "games.FrostbiteConquest.phoenix"),
    SCOUT(Material.GLOW_INK_SAC, "games.FrostbiteConquest.scout"),
    DECOY(Material.ARMOR_STAND, "games.FrostbiteConquest.decoy");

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
        if (this == EMBER) return MessageConfig.codeText("games.FrostbiteConquest.ember-hint");
        if (this == HOT_ROD) return MessageConfig.codeText("games.FrostbiteConquest.hot-rod-hint");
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

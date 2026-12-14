package ink.ziip.championshipscore.core.game.model;

import org.bukkit.Material;

public enum LaserEquipment {
    SNIPER("sniper", Material.GOLDEN_SHOVEL),
    RIFLE("rifle", Material.COPPER_HOE),
    SMG("smg", Material.IRON_SPEAR),
    MACHINE("machine", Material.STONE_SPEAR),
    SHOTGUN("shotgun", Material.DIAMOND_AXE);
    private final String id;
    private final Material material;

    LaserEquipment(String id, Material material) {
        this.id = id;
        this.material = material;
    }

    public String id() {
        return id;
    }

    public Material material() {
        return material;
    }
}

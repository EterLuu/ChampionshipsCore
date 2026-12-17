package ink.ziip.championshipscore.platform.bukkit.map;

import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;

public final class VirtualMaps {
    private VirtualMaps() {}

    @SuppressWarnings("deprecation")
    public static void bindMapId(ItemStack item, int virtualMapId) {
        if (virtualMapId < 1_048_576
                || virtualMapId > 1_999_999
                || !item.editMeta(MapMeta.class, meta -> meta.setMapId(virtualMapId)))
            throw new IllegalArgumentException("Invalid virtual map binding: " + virtualMapId);
    }

    @SuppressWarnings("deprecation")
    public static boolean boundTo(ItemStack item, int id) {
        return item != null
                && item.getItemMeta() instanceof MapMeta map
                && map.hasMapId()
                && map.getMapId() == id;
    }
}

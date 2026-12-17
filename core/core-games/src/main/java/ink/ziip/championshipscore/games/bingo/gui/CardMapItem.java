package ink.ziip.championshipscore.games.bingo.gui;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.games.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMaps;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * Builds the filled-map item that is a team's primary bingo card. Bound to a live {@link
 * BingoCardMapRenderer}, and tagged in PDC (value = team id) so right-clicking it opens the detail
 * chest GUI.
 */
public final class CardMapItem {
    /** PDC key marking a card map; value is the team id. */
    public static final NamespacedKey CARD_KEY =
            NamespacedKey.fromString("championshipscore:bingo_card");

    /** Marker stored in the card held by spectators. */
    public static final String SPECTATOR_CARD_ID = "__spectator__";

    private CardMapItem() {}

    /**
     * True if the stack is a bingo card map (tagged in PDC), regardless of which team it belongs
     * to.
     */
    public static boolean isCard(ItemStack item) {
        if (CARD_KEY == null || item == null || item.getType() != Material.FILLED_MAP) return false;
        var meta = item.getItemMeta();
        return meta != null
                && meta.getPersistentDataContainer().has(CARD_KEY, PersistentDataType.STRING);
    }

    public static ItemStack create(int mapId, ChampionshipTeam team) {
        return create(mapId, team, team == null);
    }

    public static ItemStack create(int mapId, ChampionshipTeam team, boolean spectator) {
        String teamId = spectator ? SPECTATOR_CARD_ID : BingoTeamAdapter.id(team);
        var msg = MessageService.global();
        ItemStack item = new ItemStack(Material.FILLED_MAP);
        VirtualMaps.bindMapId(item, mapId);
        item.editMeta(
                MapMeta.class,
                meta -> {
                    meta.displayName(
                            team == null
                                    ? msg.component("card.spectator_map_name")
                                    : msg.component("card.map_name", team.getName()));
                    meta.lore(java.util.List.of(msg.component("card.map_hint")));
                    meta.getPersistentDataContainer()
                            .set(CARD_KEY, PersistentDataType.STRING, teamId);
                });
        return item;
    }
}

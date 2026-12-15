package ink.ziip.championshipscore.games.craftingfeast.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.craftingfeast.CraftingFeastManager;
import ink.ziip.championshipscore.games.craftingfeast.config.CraftingFeastConfig;
import ink.ziip.championshipscore.games.craftingfeast.runtime.CraftingFeastSession;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.OfflinePlayer;

public class CraftingFeastExpansion extends BaseGamePlaceholder<ArenaSlot<CraftingFeastConfig>> {
    public CraftingFeastExpansion(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public String getIdentifier() {
        return "craftingfeast";
    }

    @Override
    protected CraftingFeastManager getManager() {
        return plugin.getGameManager().manager(GameModule.CRAFTING_FEAST);
    }

    @Override
    protected String onGameRequest(OfflinePlayer player, String params) {
        if (player == null) return null;
        for (String metric :
                new String[] {"score", "completed", "missed", "delivered", "rating", "streak"}) {
            String prefix = "player_" + metric + "_";
            if (!params.startsWith(prefix)) continue;
            CraftingFeastSession area = resolveSession(params, prefix, player);
            org.bukkit.entity.Player online = player.getPlayer();
            if (area == null || online == null || area.slot().notAreaPlayer(online)) {
                return ink.ziip.championshipscore.core.config.message.ScoreMessages
                        .PLACEHOLDER_NONE;
            }
            return switch (metric) {
                case "score" -> LegacyText.formatPoints(area.score(player.getUniqueId()));
                case "completed" -> Integer.toString(area.completed(player.getUniqueId()));
                case "missed" -> Integer.toString(area.missed(player.getUniqueId()));
                case "delivered" -> Integer.toString(area.delivered(player.getUniqueId()));
                case "rating" -> LegacyText.translateColorCodes(area.rating(player.getUniqueId()));
                default -> Integer.toString(area.streak(player.getUniqueId()));
            };
        }
        return null;
    }

    private CraftingFeastSession resolveSession(
            String params, String prefix, OfflinePlayer player) {
        var slot = resolveArea(params, prefix, player);
        return slot != null && slot.activeSession() instanceof CraftingFeastSession session
                ? session
                : null;
    }
}

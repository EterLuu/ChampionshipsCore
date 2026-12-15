package ink.ziip.championshipscore.games.battlebox.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.battlebox.BattleBoxManager;
import ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig;
import ink.ziip.championshipscore.games.battlebox.model.BBWeaponKitEnum;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxMatch;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxSession;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class BattleBoxExpansion extends BaseGamePlaceholder<ArenaSlot<BattleBoxConfig>> {
    public BattleBoxExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "battlebox";
    }

    @Override
    protected BattleBoxManager getManager() {
        return plugin.getGameManager().manager(GameModule.BATTLE_BOX);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Match-relative placeholders (the requesting player's own match within the area) */

        if (params.startsWith("area_team_") || params.startsWith("area_rival_")) {
            boolean rival = params.startsWith("area_rival_");
            BattleBoxSession battleBoxArea =
                    resolveSession(params, rival ? "area_rival_" : "area_team_", offlinePlayer);
            Player matchPlayer = offlinePlayer.getPlayer();
            if (battleBoxArea == null || matchPlayer == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            BattleBoxMatch match = battleBoxArea.matchOf(matchPlayer);
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(matchPlayer);
            if (match == null || team == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam result = rival ? match.rivalOf(team) : team;
            if (result == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return result.getColoredName();
        }

        /* Player required placeholders */

        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_kits_")) {
            BattleBoxSession battleBoxArea = resolveSession(params, "player_kits_", offlinePlayer);
            if (battleBoxArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            BBWeaponKitEnum kits = battleBoxArea.getPlayerCurrentWeaponKit(player);
            if (kits == null) return ScoreMessages.PLACEHOLDER_NONE;
            return kits.toString();
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    private BattleBoxSession resolveSession(String params, String prefix, OfflinePlayer player) {
        return active(resolveArea(params, prefix, player));
    }

    private static BattleBoxSession active(ArenaSlot<BattleBoxConfig> slot) {
        return slot != null && slot.activeSession() instanceof BattleBoxSession session
                ? session
                : null;
    }
}

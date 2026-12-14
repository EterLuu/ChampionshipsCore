package ink.ziip.championshipscore.games.battlebox.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.battlebox.model.BBWeaponKitEnum;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.games.battlebox.runtime.BattleBoxMatch;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class BattleBoxExpansion extends BaseGamePlaceholder<BattleBoxArea> {
    public BattleBoxExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "battlebox";
    }

    @Override
    protected BaseGameInstanceManager<BattleBoxArea> getManager() {
        return plugin.getGameManager().manager(GameModule.BATTLE_BOX);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Match-relative placeholders (the requesting player's own match within the area) */

        if (params.startsWith("area_team_") || params.startsWith("area_rival_")) {
            boolean rival = params.startsWith("area_rival_");
            BattleBoxArea battleBoxArea =
                    resolveArea(params, rival ? "area_rival_" : "area_team_", offlinePlayer);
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
            BattleBoxArea battleBoxArea = resolveArea(params, "player_kits_", offlinePlayer);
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
}

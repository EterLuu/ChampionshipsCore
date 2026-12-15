package ink.ziip.championshipscore.games.dodgebolt.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.dodgebolt.DodgeboltManager;
import ink.ziip.championshipscore.games.dodgebolt.config.DodgeboltConfig;
import ink.ziip.championshipscore.games.dodgebolt.model.DodgeboltSide;
import ink.ziip.championshipscore.games.dodgebolt.runtime.DodgeboltSession;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class DodgeboltExpansion extends BaseGamePlaceholder<ArenaSlot<DodgeboltConfig>> {
    public DodgeboltExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "dodgebolt";
    }

    @Override
    protected DodgeboltManager getManager() {
        return plugin.getGameManager().manager(GameModule.DODGEBOLT);
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {
        if (params.startsWith("area_round_")) {
            DodgeboltSession area = live(resolveArea(params, "area_round_", offlinePlayer));
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(area.getRoundNumber());
        }
        if (params.startsWith("area_shots_")) {
            DodgeboltSession area = live(resolveArea(params, "area_shots_", offlinePlayer));
            return area == null
                    ? ScoreMessages.PLACEHOLDER_NONE
                    : String.valueOf(area.getShotsThisRound());
        }
        for (DodgeboltSide side : DodgeboltSide.values()) {
            String sideName = side.name().toLowerCase(java.util.Locale.ROOT);
            String teamPrefix = "area_" + sideName + "_team_";
            if (params.startsWith(teamPrefix)) {
                DodgeboltSession area = live(resolveArea(params, teamPrefix, offlinePlayer));
                ChampionshipTeam team = area == null ? null : teamOf(area, side);
                return team == null ? ScoreMessages.PLACEHOLDER_NONE : team.getColoredName();
            }
            String winsPrefix = "area_" + sideName + "_wins_";
            if (params.startsWith(winsPrefix)) {
                DodgeboltSession area = live(resolveArea(params, winsPrefix, offlinePlayer));
                if (area == null) return ScoreMessages.PLACEHOLDER_NONE;
                return String.valueOf(
                        side == DodgeboltSide.RIGHT ? area.getRightWins() : area.getLeftWins());
            }
            String alivePrefix = "area_" + sideName + "_alive_";
            if (params.startsWith(alivePrefix)) {
                DodgeboltSession area = live(resolveArea(params, alivePrefix, offlinePlayer));
                return area == null
                        ? ScoreMessages.PLACEHOLDER_NONE
                        : String.valueOf(area.getAliveCount(side));
            }
        }
        return null;
    }

    private ChampionshipTeam teamOf(DodgeboltSession area, DodgeboltSide side) {
        return side == DodgeboltSide.RIGHT ? area.rightTeam() : area.leftTeam();
    }

    private DodgeboltSession live(ArenaSlot<DodgeboltConfig> slot) {
        return slot == null ? null : (DodgeboltSession) slot.activeSession();
    }
}

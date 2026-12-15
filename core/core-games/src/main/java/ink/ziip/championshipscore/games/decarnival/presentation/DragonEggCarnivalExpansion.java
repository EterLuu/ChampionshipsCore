package ink.ziip.championshipscore.games.decarnival.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.BaseGamePlaceholder;
import ink.ziip.championshipscore.games.decarnival.DragonEggCarnivalManager;
import ink.ziip.championshipscore.games.decarnival.config.DragonEggCarnivalConfig;
import ink.ziip.championshipscore.games.decarnival.runtime.DragonEggCarnivalSession;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class DragonEggCarnivalExpansion
        extends BaseGamePlaceholder<ArenaSlot<DragonEggCarnivalConfig>> {
    public DragonEggCarnivalExpansion(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "decarnival";
    }

    @Override
    protected DragonEggCarnivalManager getManager() {
        return plugin.getGameManager().manager(GameModule.DRAGON_EGG_CARNIVAL);
    }

    @Override
    protected String areaTimer(ArenaSlot<DragonEggCarnivalConfig> slot) {
        if (slot.getGameStageEnum() != GameStageEnum.PROGRESS) {
            return String.valueOf(0);
        }
        return String.valueOf(slot.getTimer());
    }

    @Override
    protected String onGameRequest(OfflinePlayer offlinePlayer, String params) {

        /* Non-Player required placeholders */

        if (params.startsWith("area_team_wins_")) {
            DragonEggCarnivalSession dragonEggCarnivalArea =
                    live(resolveArea(params, "area_team_wins_", offlinePlayer));
            if (dragonEggCarnivalArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam team = displayedTeam(dragonEggCarnivalArea, offlinePlayer, false);
            return String.valueOf(pointsOf(dragonEggCarnivalArea, team));
        }
        if (params.startsWith("area_team_")) {
            DragonEggCarnivalSession dragonEggCarnivalArea =
                    live(resolveArea(params, "area_team_", offlinePlayer));
            if (dragonEggCarnivalArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam championshipTeam =
                    displayedTeam(dragonEggCarnivalArea, offlinePlayer, false);
            if (championshipTeam == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return championshipTeam.getColoredName();
        }
        if (params.startsWith("area_rival_wins_")) {
            DragonEggCarnivalSession dragonEggCarnivalArea =
                    live(resolveArea(params, "area_rival_wins_", offlinePlayer));
            if (dragonEggCarnivalArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam team = displayedTeam(dragonEggCarnivalArea, offlinePlayer, true);
            return String.valueOf(pointsOf(dragonEggCarnivalArea, team));
        }
        if (params.startsWith("area_rival_")) {
            DragonEggCarnivalSession dragonEggCarnivalArea =
                    live(resolveArea(params, "area_rival_", offlinePlayer));
            if (dragonEggCarnivalArea == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            ChampionshipTeam championshipTeam =
                    displayedTeam(dragonEggCarnivalArea, offlinePlayer, true);
            if (championshipTeam == null) {
                return ScoreMessages.PLACEHOLDER_NONE;
            }
            return championshipTeam.getColoredName();
        }
        // Placeholder is unknown by the Expansion
        return null;
    }

    private ChampionshipTeam displayedTeam(
            DragonEggCarnivalSession area, OfflinePlayer viewer, boolean rival) {
        ChampionshipTeam own =
                viewer == null ? null : plugin.getTeamManager().getTeamByPlayer(viewer);
        if (own != null && (own.equals(area.rightTeam()) || own.equals(area.leftTeam()))) {
            if (!rival) return own;
            return own.equals(area.rightTeam()) ? area.leftTeam() : area.rightTeam();
        }
        return rival ? area.rightTeam() : area.leftTeam();
    }

    private static int pointsOf(DragonEggCarnivalSession area, ChampionshipTeam team) {
        if (team == null) return 0;
        return team.equals(area.rightTeam()) ? area.getRightTeamPoints() : area.getLeftTeamPoints();
    }

    private DragonEggCarnivalSession live(ArenaSlot<DragonEggCarnivalConfig> slot) {
        return slot == null ? null : (DragonEggCarnivalSession) slot.activeSession();
    }
}

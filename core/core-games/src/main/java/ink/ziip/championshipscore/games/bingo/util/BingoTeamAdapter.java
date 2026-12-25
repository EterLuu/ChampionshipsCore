package ink.ziip.championshipscore.games.bingo.util;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Maps the frozen team list to engine IDs and display attributes. Live team objects have identity
 * semantics. Their names and colours are presentation values.
 */
public final class BingoTeamAdapter {
    private BingoTeamAdapter() {}

    /** DAILY team IDs are negative. The frozen order supplies their match-local IDs. */
    public static int scoringId(ChampionshipTeam team, int index) {
        return team.getId() < 0 ? index : team.getId();
    }

    public static java.util.Map<Integer, ChampionshipTeam> byScoringId(
            java.util.List<ChampionshipTeam> teams) {
        var index = new java.util.HashMap<Integer, ChampionshipTeam>();
        for (int i = 0; i < teams.size(); i++) {
            var team = teams.get(i);
            if (index.put(scoringId(team, i), team) != null)
                throw new IllegalArgumentException("Duplicate Bingo scoring ID");
        }
        return java.util.Map.copyOf(index);
    }

    /** Both boards split cooperative remainders in this order. */
    public static java.util.List<java.util.UUID> canonicalMembers(ChampionshipTeam team) {
        return team.getMembers().stream().sorted().toList();
    }

    /** Stable per-team id used to key completions. */
    public static String id(@NotNull ChampionshipTeam team) {
        return team.getName();
    }

    /** Free-form RGB colour for the team's card-map fills and chat names, defaulting to white. */
    public static TextColor color(@Nullable ChampionshipTeam team) {
        if (team == null) return NamedTextColor.WHITE;
        TextColor color = TeamColors.parse(team.getColorCode());
        return color != null ? color : NamedTextColor.WHITE;
    }
}

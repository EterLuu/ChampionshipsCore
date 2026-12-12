package ink.ziip.championshipscore.api.game.bingo.util;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Adapts CC's dynamic {@link ChampionshipTeam} to the two values the bingo mechanics need from a
 * team: a stable string id (used to key per-team completions on a {@code GameTask}) and an
 * Adventure {@link TextColor} (used to tint the card map and chest GUI).
 *
 * <p>CC teams are created at runtime from the database, so both values are derived on the fly. The
 * id is the team name (CC's {@link ChampionshipTeam} equals/hashCode are keyed on the name, so it
 * is unique and stable); the colour is parsed from the team's raw {@code #RRGGBB} colour value.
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

    /** Stable per-team id used to key completions. */
    public static String id(@NotNull ChampionshipTeam team) {
        return team.getName();
    }

    /** Free-form RGB colour for the team's card-map fills and chat names, defaulting to white. */
    public static TextColor color(@Nullable ChampionshipTeam team) {
        if (team == null) return NamedTextColor.WHITE;
        TextColor color = TextColor.fromHexString(team.getColorCode());
        return color != null ? color : NamedTextColor.WHITE;
    }
}

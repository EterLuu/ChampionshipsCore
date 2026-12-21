package ink.ziip.championshipscore.core.daily.queue;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The same colour and canonical team name are used in the lobby and in the remote roster. */
public final class DailyTeams {
    private DailyTeams() {}

    private static final String[] TEAM_COLORS = {
        "RED", "GREEN", "BLUE", "YELLOW", "CYAN", "PURPLE", "ORANGE", "WHITE",
        "LIME", "PINK", "LIGHT_BLUE", "MAGENTA", "GRAY", "BLACK", "BROWN", "LIGHT_GRAY"
    };
    private static final String[] TEAM_CODES = {
        "#ff5555", "#55ff55", "#5555ff", "#ffff55", "#55ffff", "#aa00aa", "#ffaa00", "#ffffff",
        "#00aa00", "#ff55ff", "#00aaaa", "#aa0000", "#aaaaaa", "#000000", "#555555", "#aaaaaa"
    };

    /**
     * DAILY teams are deliberately identified only by their assigned Minecraft colour. This keeps
     * public-match presentation separate from a player's persistent championship team.
     */
    public static @NotNull String teamNameForColor(@NotNull String colorName) {
        String suffix = DailyMessages.DAILY_TEAM_SUFFIX;
        for (int index = 0; index < TEAM_COLORS.length; index++) {
            if (TEAM_COLORS[index].equalsIgnoreCase(colorName))
                return String.join("", teamColorName(index), suffix);
        }
        return String.join("", colorName, suffix);
    }

    private static @NotNull String teamColorName(int index) {
        java.util.List<String> names = DailyMessages.DAILY_TEAM_NAMES;
        if (names != null && index >= 0 && index < names.size()) return names.get(index);
        return TEAM_COLORS[index].toLowerCase(java.util.Locale.ROOT).replace("_", " ");
    }

    static List<ChampionshipTeam> create(
            RuntimePlugin plugin, GameTypeEnum game, List<Set<UUID>> allocations) {
        boolean factions = game == GameTypeEnum.MineHunt;
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        List<ChampionshipTeam> teams = new ArrayList<>();
        try {
            for (int index = 0; index < allocations.size(); index++) {
                int color = factions ? 1 - index : index % TEAM_COLORS.length;
                String display =
                        factions
                                ? MessageConfig.codeText(
                                        index == 0
                                                ? "games.MineHunt.runner"
                                                : "games.MineHunt.hunter")
                                : teamNameForColor(TEAM_COLORS[color]);
                teams.add(
                        plugin.getTeamManager()
                                .createTransientTeam(
                                        "ccd" + token + index,
                                        display,
                                        TEAM_COLORS[color],
                                        TEAM_CODES[color],
                                        allocations.get(index)));
            }
            return List.copyOf(teams);
        } catch (RuntimeException failure) {
            plugin.getTeamManager().removeTransientTeams(teams);
            throw failure;
        }
    }
}

package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One snapshot per visible match and menu refresh. Physical arena numbers can be sparse. */
final class SpectatorArenaRoster {
    private static final int MAX_TEAMS = 4;
    private static final int LINE_WIDTH = 34;
    private static final String PATH =
            MenuId.SPECTATOR_SUB_ARENA_SELECTOR.item("destination") + ".roster.";
    private final Map<Integer, Map<ChampionshipTeam, List<String>>> arenas = new HashMap<>();

    SpectatorArenaRoster(MatchSession<?> match) {
        for (var team : match.teams()) {
            for (var member : team.getTeamMemberEntries()) {
                var id = member.getUuid();
                if (!match.contains(id)) continue;
                int arena = match.focusArena(id);
                if (arena < 0) continue;
                arenas.computeIfAbsent(arena, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(team, ignored -> new ArrayList<>())
                        .add(member.getUsername());
            }
        }
    }

    List<Component> lines(int arena) {
        var teams = arenas.get(arena);
        if (teams == null) return List.of(GuiConfig.component(PATH + "empty"));
        var rows = new ArrayList<Component>();
        int total = teams.values().stream().mapToInt(List::size).sum();
        rows.add(
                GuiConfig.component(
                        PATH + "summary", Map.of("teams", teams.size(), "players", total)));
        int shown = 0;
        int remaining = total;
        for (var entry : teams.entrySet()) {
            if (shown == MAX_TEAMS) break;
            var team = entry.getKey();
            var names = entry.getValue();
            rows.add(
                    GuiConfig.component(
                            PATH + "team",
                            Map.of(
                                    "team",
                                            Component.text(
                                                    shortName(team.getName()),
                                                    TeamColors.parse(team.getColorCode())),
                                    "count", names.size())));
            appendNames(rows, names, teams.size() <= 2 ? 2 : 1);
            remaining -= names.size();
            shown++;
        }
        if (remaining > 0)
            rows.add(
                    GuiConfig.component(
                            PATH + "more-teams",
                            Map.of("teams", teams.size() - shown, "players", remaining)));
        return rows;
    }

    private static String shortName(String name) {
        return name.codePointCount(0, name.length()) <= 16
                ? name
                : name.substring(0, name.offsetByCodePoints(0, 15)) + "…";
    }

    private static void appendNames(List<Component> rows, List<String> names, int lines) {
        int index = 0;
        for (int line = 0; line < lines && index < names.size(); line++) {
            var text = new StringBuilder();
            while (index < names.size()) {
                String name = shortName(names.get(index));
                if (!text.isEmpty() && text.length() + 2 + name.length() > LINE_WIDTH) break;
                if (!text.isEmpty()) text.append(", ");
                text.append(name);
                index++;
            }
            int left = names.size() - index;
            var more =
                    line + 1 == lines && left > 0
                            ? GuiConfig.component(PATH + "more-players", Map.of("count", left))
                            : Component.empty();
            rows.add(
                    GuiConfig.component(
                            PATH + "players", Map.of("names", text.toString(), "more", more)));
        }
    }
}

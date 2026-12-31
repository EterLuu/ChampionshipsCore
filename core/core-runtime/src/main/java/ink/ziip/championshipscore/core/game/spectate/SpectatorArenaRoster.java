package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.core.gui.MenuId;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** One snapshot per visible match and menu refresh. Physical arena numbers can be sparse. */
final class SpectatorArenaRoster {
    private static final int MAX_TEAMS = 4;
    private static final int LINE_WIDTH = 34;
    private static final String PATH =
            MenuId.SPECTATOR_SUB_ARENA_SELECTOR.item("destination") + ".roster.";

    private record Seat(String name, boolean active, SpectatorRole role) {}

    private final Map<Integer, Map<ChampionshipTeam, List<Seat>>> arenas = new HashMap<>();

    SpectatorArenaRoster(MatchSession<?> match, Function<UUID, SpectatorRole> roles) {
        for (var team : match.teams()) {
            for (var member : team.getTeamMemberEntries()) {
                var id = member.getUuid();
                if (!match.contains(id)) continue;
                int arena = match.focusArena(id);
                if (arena < 0) continue;
                arenas.computeIfAbsent(arena, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(team, ignored -> new ArrayList<>())
                        .add(
                                new Seat(
                                        member.getUsername(),
                                        match.isGameplayParticipant(id),
                                        roles.apply(id)));
            }
        }
    }

    private static int active(List<Seat> seats) {
        return (int) seats.stream().filter(Seat::active).count();
    }

    List<Component> lines(int arena) {
        var teams = arenas.get(arena);
        if (teams == null) return List.of(GuiConfig.component(PATH + "empty"));
        var rows = new ArrayList<Component>();
        int total = teams.values().stream().mapToInt(List::size).sum();
        rows.add(
                GuiConfig.component(
                        PATH + "summary",
                        Map.of(
                                "teams",
                                teams.size(),
                                "players",
                                total,
                                "active",
                                teams.values().stream()
                                        .mapToInt(SpectatorArenaRoster::active)
                                        .sum())));
        int shown = 0;
        int remaining = total;
        var ordered = new ArrayList<>(teams.entrySet());
        ordered.sort(Comparator.comparingInt(entry -> -active(entry.getValue())));
        for (var entry : ordered) {
            if (shown == MAX_TEAMS) break;
            var team = entry.getKey();
            var seats = entry.getValue();
            boolean compact = teams.size() > 2 || seats.size() > 3;
            var names =
                    seats.stream()
                            .sorted(Comparator.comparing(Seat::active).reversed())
                            .map(
                                    seat -> {
                                        String name = shortName(seat.name());
                                        if (seat.active() || compact) return name;
                                        var style = GuiConfig.spectatorView();
                                        String state =
                                                seat.role().watching()
                                                        ? style.roleName(seat.role())
                                                        : style.raw("offline");
                                        return name + " (" + state + ")";
                                    })
                            .toList();
            rows.add(
                    GuiConfig.component(
                            PATH + "team",
                            Map.of(
                                    "team",
                                    Component.text(
                                            shortName(team.getName()),
                                            TeamColors.parse(team.getColorCode())),
                                    "count",
                                    names.size(),
                                    "active",
                                    active(seats))));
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
                String name = names.get(index);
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

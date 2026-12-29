package ink.ziip.championshipscore.games.frosthunter.presentation;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.games.frosthunter.model.HuntRound;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import java.util.*;
import java.util.stream.Collectors;

public final class FrostHunterSidebar {
    private FrostHunterSidebar() {}

    public static void contribute(
            SidebarContribution board,
            Map<Integer, ChampionshipTeam> teams,
            HuntRound round,
            int present) {
        var team = board.viewerTeam();
        if (team == null || board.spectator() && !board.overview())
            team =
                    teams.values().stream()
                            .filter(t -> t.isTeamMember(board.subject()))
                            .findFirst()
                            .orElse(null);
        var ring = round == null ? List.<Integer>of() : round.ring().order();
        var prey =
                round == null || team == null ? null : teams.get(round.ring().prey(team.getId()));
        board.put("frosthunter.prey", prey == null ? "—" : prey.getColoredName());
        board.put(
                "frosthunter.players",
                Integer.toString(
                        round == null ? present : ring.stream().mapToInt(round::living).sum()));
        board.put(
                "frosthunter.teams", Integer.toString(round == null ? teams.size() : ring.size()));
        if (board.spectator())
            board.put(
                    "frosthunter.ring",
                    ring.isEmpty()
                            ? "—"
                            : ring.stream()
                                    .map(
                                            i ->
                                                    LegacyText.translateColorCodes(
                                                                    teams.get(i).getColorCode())
                                                            + "■")
                                    .collect(Collectors.joining("›")));
    }
}

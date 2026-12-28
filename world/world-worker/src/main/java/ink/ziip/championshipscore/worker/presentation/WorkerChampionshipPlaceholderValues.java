package ink.ziip.championshipscore.worker.presentation;

import ink.ziip.championshipscore.platform.bukkit.text.ChampionshipTabText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.PlayerTextFormat;

/** Pure resolver kept separate from PlaceholderAPI so manifest semantics remain unit-testable. */
public final class WorkerChampionshipPlaceholderValues {
    private WorkerChampionshipPlaceholderValues() {}

    static String resolve(
            PlayerSnapshot player,
            TeamSnapshot team,
            WorldMatchPresentation presentation,
            String params) {
        return resolve(player, team, presentation, params, false);
    }

    static String resolve(
            PlayerSnapshot player,
            TeamSnapshot team,
            WorldMatchPresentation presentation,
            String params,
            boolean daily) {
        return resolve(player, team, presentation, params, daily, false);
    }

    public static String resolve(
            PlayerSnapshot player,
            TeamSnapshot team,
            WorldMatchPresentation presentation,
            String params,
            boolean daily,
            boolean formalAdmin) {
        presentation = WorkerTheme.templates(presentation);
        PlayerTextFormat format = PlayerTextFormat.from(presentation.messages());
        String none = presentation.message("papi.none");
        String spectator = presentation.message("papi.spectator");
        if (params.equals("tab_prefix")) {
            if (!daily && formalAdmin) {
                return ChampionshipTabText.bracketedPrefix(
                        format, LegacyText.translateColorCodes(format.adminLabel()));
            }
            if (daily && player != null && player.role() == ParticipantRole.PLAYER) {
                return ChampionshipTabText.gamePrefix(format, presentation.message("game.name"));
            }
            String name =
                    team == null
                            ? daily && player != null && player.role() == ParticipantRole.SPECTATOR
                                    ? presentation
                                            .message("presentation.daily-game")
                                            .replace("%game%", presentation.message("game.name"))
                                    : spectator
                            : LegacyText.translateColorCodes(team.colorCode()) + team.name();
            return ChampionshipTabText.bracketedPrefix(format, name);
        }
        if (params.equals("tab_name_color")) {
            boolean activePlayer =
                    player != null && player.role() == ParticipantRole.PLAYER && team != null;
            return ChampionshipTabText.playerNameColor(
                    format, team == null ? null : team.colorCode(), activePlayer);
        }
        // The manifest carries roles but no reason yet, so the shared Tab layout gets no status
        // here.
        if (params.equals("tab_suffix")) return "";
        if (params.equals("tab_footer_status")) {
            if (daily && team != null)
                return ChampionshipTabText.dailyTeamFooter(
                        presentation.message("presentation.tab.daily-team-footer"),
                        LegacyText.translateColorCodes(team.colorCode()) + team.name());
            if (daily)
                return ChampionshipTabText.currentGameFooter(
                        presentation.message("presentation.tab.current-game-footer"),
                        presentation.message("game.name"));
            String name =
                    team == null
                            ? spectator
                            : LegacyText.translateColorCodes(team.colorCode()) + team.name();
            return ChampionshipTabText.teamFooter(
                    presentation.message("presentation.tab.team-footer"),
                    name,
                    team == null ? 0D : team.points());
        }

        if (params.startsWith("player_team_name_no_color")) {
            return team == null ? spectator : team.name();
        }
        if (params.startsWith("player_team_name")) {
            return team == null
                    ? spectator
                    : LegacyText.translateColorCodes(team.colorCode()) + team.name();
        }
        if (params.startsWith("player_team_color_code")) {
            return team == null ? none : team.colorCode();
        }
        if (params.startsWith("player_team_color")) {
            return team == null ? none : team.colorName();
        }
        if (params.startsWith("player_points")) {
            return LegacyText.formatPoints(player == null ? 0D : player.points());
        }
        if (params.startsWith("player_team_points")) {
            if (daily) return "0";
            return LegacyText.formatPoints(team == null ? 0D : team.points());
        }
        return null;
    }
}

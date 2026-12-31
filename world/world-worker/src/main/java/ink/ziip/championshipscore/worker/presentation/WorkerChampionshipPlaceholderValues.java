package ink.ziip.championshipscore.worker.presentation;

import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.text.ChampionshipTabText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation.Sideline;
import ink.ziip.championshipscore.shared.presentation.PlayerTextFormat;

/** Pure resolver kept separate from PlaceholderAPI so manifest semantics remain unit-testable. */
public final class WorkerChampionshipPlaceholderValues {
    private WorkerChampionshipPlaceholderValues() {}

    public static String resolve(
            PlayerSnapshot player,
            TeamSnapshot team,
            WorldMatchPresentation presentation,
            String params,
            boolean daily,
            boolean formalAdmin,
            Sideline sideline) {
        if (params.equals("tab_suffix"))
            return sideline == null ? "" : presentation.message(sideline.tabKey());
        boolean guest =
                player != null && player.role() == ParticipantRole.SPECTATOR && sideline == null;
        if (guest
                && params.equals("tab_prefix")
                && presentation.messages().containsKey(WorldMatchPresentation.VIEWER_BADGE))
            return LegacyText.translateColorCodes(
                    presentation.message(WorldMatchPresentation.VIEWER_BADGE),
                    WorkerTheme.format(presentation));
        if (params.equals("tab_name_color")
                && (sideline != null
                        || guest
                                && presentation
                                        .messages()
                                        .containsKey(WorldMatchPresentation.VIEWER_BADGE))) {
            var role = guest ? SpectatorRole.GUEST : SpectatorRole.valueOf(sideline.name());
            return LegacyText.translateLegacy(role.color().asHexString());
        }
        presentation = WorkerTheme.templates(presentation);
        PlayerTextFormat format = PlayerTextFormat.from(presentation.messages());
        String none = presentation.message("papi.none");
        String spectator = presentation.message("papi.spectator");
        if (params.equals("tab_prefix")) {
            if (!daily && formalAdmin) {
                return ChampionshipTabText.bracketedPrefix(
                        format, LegacyText.translateColorCodes(format.adminLabel()));
            }
            if (daily
                    && player != null
                    && (player.role() == ParticipantRole.PLAYER || sideline != null)) {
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

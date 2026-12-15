package ink.ziip.championshipscore.core.config;

import java.util.List;
import java.util.Map;

/** Exact replacements only. Named maps and third-party PAPI expressions keep their meaning. */
final class SidebarTokenMigration {
    private SidebarTokenMigration() {}

    private static final Map<String, String> TOKENS =
            Map.ofEntries(
                    Map.entry("%schedule_round_total%", "{lobby.round-total}"),
                    Map.entry("%schedule_round_max%", "{lobby.round-max}"),
                    Map.entry("%schedule_round_points%", "{lobby.round-weight}"),
                    Map.entry("%cc_player_points%", "{lobby.player-points}"),
                    Map.entry("%cc_player_rank%", "{lobby.player-rank}"),
                    Map.entry("%cc_player_team_points%", "{lobby.team-points}"),
                    Map.entry("%cc_player_team_rank%", "{lobby.team-rank}"),
                    Map.entry("%battlebox_player_kits_[areaName]%", "{battlebox.kit}"),
                    Map.entry("%parkourtag_player_role_[areaName]%", "{parkourtag.role}"),
                    Map.entry("%tntrun_area_survived_players_[areaName]%", "{tntrun.alive}"),
                    Map.entry(
                            "%tntrun_area_tnt_rain_countdown_[areaName]%",
                            "{tntrun.rain-countdown}"),
                    Map.entry(
                            "%skywars_player_border_distance_[areaName]%",
                            "{skyisland.border-distance}"),
                    Map.entry("%skywars_area_survived_teams_[areaName]%", "{skyisland.teams}"),
                    Map.entry("%skywars_area_survived_players_[areaName]%", "{skyisland.alive}"),
                    Map.entry(
                            "%skyblockle_player_border_distance_[areaName]%",
                            "{skyisland.border-distance}"),
                    Map.entry("%skyblockle_area_survived_teams_[areaName]%", "{skyisland.teams}"),
                    Map.entry("%skyblockle_area_survived_players_[areaName]%", "{skyisland.alive}"),
                    Map.entry("%tgttos_area_name_[areaName]%", "{game.map}"),
                    Map.entry("%tgttos_area_player_arrived_[areaName]%", "{tgttos.arrived}"),
                    Map.entry(
                            "%tgttos_player_team_not_arrived_[areaName]%",
                            "{tgttos.team-remaining}"),
                    Map.entry(
                            "%lasershowdown_player_individual_kills_[areaName]%",
                            "{lasershowdown.kills}"),
                    Map.entry(
                            "%parkourwarrior_player_total_main_checkpoints_[areaName]%",
                            "{parkourwarrior.main-total}"),
                    Map.entry(
                            "%parkourwarrior_player_main_checkpoints_[areaName]%",
                            "{parkourwarrior.star2}"),
                    Map.entry(
                            "%parkourwarrior_player_3rd_checkpoints_[areaName]%",
                            "{parkourwarrior.star3}"),
                    Map.entry(
                            "%parkourwarrior_player_4th_checkpoints_[areaName]%",
                            "{parkourwarrior.star4}"),
                    Map.entry(
                            "%parkourwarrior_player_5th_checkpoints_[areaName]%",
                            "{parkourwarrior.star5}"),
                    Map.entry(
                            "%parkourwarrior_player_progress_sub_checkpoint_[areaName]_sub1%",
                            "{parkourwarrior.sub1}"),
                    Map.entry(
                            "%parkourwarrior_player_progress_sub_checkpoint_[areaName]_sub2%",
                            "{parkourwarrior.sub2}"),
                    Map.entry(
                            "%parkourwarrior_player_progress_sub_checkpoint_[areaName]_sub3%",
                            "{parkourwarrior.sub3}"),
                    Map.entry(
                            "%parkourwarrior_player_progress_sub_checkpoint_[areaName]_sub4%",
                            "{parkourwarrior.sub4}"),
                    Map.entry("%decarnival_area_team_[areaName]%", "{decarnival.team}"),
                    Map.entry("%decarnival_area_team_wins_[areaName]%", "{decarnival.team-wins}"),
                    Map.entry("%decarnival_area_rival_[areaName]%", "{decarnival.rival}"),
                    Map.entry("%decarnival_area_rival_wins_[areaName]%", "{decarnival.rival-wins}"),
                    Map.entry("%craftingfeast_player_score_[areaName]%", "{craftingfeast.score}"),
                    Map.entry(
                            "%craftingfeast_player_completed_[areaName]%",
                            "{craftingfeast.completed}"),
                    Map.entry("%craftingfeast_player_missed_[areaName]%", "{craftingfeast.missed}"),
                    Map.entry(
                            "%craftingfeast_player_delivered_[areaName]%",
                            "{craftingfeast.delivered}"),
                    Map.entry("%craftingfeast_player_rating_[areaName]%", "{craftingfeast.rating}"),
                    Map.entry("%craftingfeast_player_streak_[areaName]%", "{craftingfeast.streak}"),
                    Map.entry("%dodgebolt_area_round_[areaName]%", "{dodgebolt.round}"),
                    Map.entry("%dodgebolt_area_right_team_[areaName]%", "{dodgebolt.right-team}"),
                    Map.entry("%dodgebolt_area_right_wins_[areaName]%", "{dodgebolt.right-wins}"),
                    Map.entry("%dodgebolt_area_right_alive_[areaName]%", "{dodgebolt.right-alive}"),
                    Map.entry("%dodgebolt_area_left_team_[areaName]%", "{dodgebolt.left-team}"),
                    Map.entry("%dodgebolt_area_left_wins_[areaName]%", "{dodgebolt.left-wins}"),
                    Map.entry("%dodgebolt_area_left_alive_[areaName]%", "{dodgebolt.left-alive}"),
                    Map.entry("%dodgebolt_area_shots_[areaName]%", "{dodgebolt.shots}"),
                    Map.entry(
                            "%buildmart_player_completed_builds_[areaName]%",
                            "{buildmart.completed}"),
                    Map.entry("%buildmart_player_total_stars_[areaName]%", "{buildmart.stars}"),
                    Map.entry(
                            "%buildmart_area_golden_blueprint_[areaName]%",
                            "{buildmart.golden-blueprint}"),
                    Map.entry(
                            "%buildmart_area_golden_countdown_[areaName]%",
                            "{buildmart.golden-countdown}"),
                    Map.entry("%acerace_player_position_[areaName]%", "{acerace.position}"),
                    Map.entry("%acerace_player_lap_[areaName]%", "{acerace.lap}"),
                    Map.entry("%acerace_player_progress_point_[areaName]%", "{acerace.checkpoint}"),
                    Map.entry("%acerace_player_checkpoint_[areaName]%", "{acerace.checkpoint}"),
                    Map.entry("%acerace_player_lap_times_[areaName]%", "{acerace.lap-times}"),
                    Map.entry("%acerace_area_finished_players_[areaName]%", "{acerace.finished}"),
                    Map.entry("{tntrun.alive-players}", "{tntrun.alive}"),
                    Map.entry("{buildmart.completed-builds}", "{buildmart.completed}"),
                    Map.entry("{buildmart.total-stars}", "{buildmart.stars}"),
                    Map.entry("{parkourwarrior.completed}", "{parkourwarrior.main-total}"),
                    Map.entry("{parkourwarrior.main}", "{parkourwarrior.star2}"),
                    Map.entry("{parkourwarrior.3rd}", "{parkourwarrior.star3}"),
                    Map.entry("{parkourwarrior.4th}", "{parkourwarrior.star4}"),
                    Map.entry("{parkourwarrior.5th}", "{parkourwarrior.star5}"));

    static Object upgrade(Object value) {
        if (value instanceof List<?> list)
            return list.stream().map(SidebarTokenMigration::upgrade).toList();
        if (!(value instanceof String text)) return value;
        for (var entry : TOKENS.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        return text;
    }
}

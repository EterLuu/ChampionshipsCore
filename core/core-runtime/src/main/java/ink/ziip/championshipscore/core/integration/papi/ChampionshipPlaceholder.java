package ink.ziip.championshipscore.core.integration.papi;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.daily.gui.DailyLeaderboardMenu;
import ink.ziip.championshipscore.core.daily.lobby.DailyPlayerSnapshot;
import ink.ziip.championshipscore.core.daily.stats.DailyLeaderboardEntry;
import ink.ziip.championshipscore.core.daily.stats.DailyMetric;
import ink.ziip.championshipscore.core.daily.stats.DailyStatSnapshot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.presentation.text.SidelineLabels;
import ink.ziip.championshipscore.platform.bukkit.text.ChampionshipTabText;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

public class ChampionshipPlaceholder extends BasePlaceholder {
    public ChampionshipPlaceholder(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "cc";
    }

    @Override
    public String onRequest(OfflinePlayer offlinePlayer, String params) {
        if (params == null) return null;
        if (params.startsWith("daily_"))
            return daily(offlinePlayer, params.substring("daily_".length()));
        if (offlinePlayer == null)
            return ChampionshipTabText.isTabField(params) ? "" : ScoreMessages.PLACEHOLDER_NONE;
        if (params.equals("tab_prefix")) return tabPrefix(offlinePlayer);
        if (params.equals("tab_name_color")) return tabNameColor(offlinePlayer);
        if (params.equals("tab_suffix")) return tabSuffix(offlinePlayer);
        if (params.equals("tab_footer_status")) return tabFooterStatus(offlinePlayer);
        if (params.startsWith("player_team_name_no_color")) {
            ChampionshipTeam championshipTeam = visibleTeam(offlinePlayer);
            if (championshipTeam == null) return ScoreMessages.PLACEHOLDER_SPECTATOR;

            return championshipTeam.getName();
        }
        if (params.startsWith("player_team_name")) {
            ChampionshipTeam championshipTeam = visibleTeam(offlinePlayer);
            if (championshipTeam == null) return ScoreMessages.PLACEHOLDER_SPECTATOR;

            return championshipTeam.getColoredName();
        }
        if (params.startsWith("player_team_color_code")) {
            ChampionshipTeam championshipTeam = visibleTeam(offlinePlayer);
            if (championshipTeam == null) return ScoreMessages.PLACEHOLDER_NONE;

            return championshipTeam.getColorCode();
        }
        if (params.startsWith("player_team_color")) {
            ChampionshipTeam championshipTeam = visibleTeam(offlinePlayer);
            if (championshipTeam == null) return ScoreMessages.PLACEHOLDER_NONE;

            return championshipTeam.getColorName();
        }

        if (params.startsWith("player_points")) {
            return LegacyText.formatPoints(
                    plugin.getRankManager().getPlayerPoints(offlinePlayer.getUniqueId()));
        }
        if (params.startsWith("player_team_points")) {
            if (isDaily()) return "0";
            return LegacyText.formatPoints(
                    plugin.getRankManager().getPlayerTeamPoints(offlinePlayer.getUniqueId()));
        }
        if (params.startsWith("player_rank")) {
            int rank = plugin.getRankManager().getPlayerRank(offlinePlayer.getUniqueId());
            return rank <= 0 || rank == Integer.MAX_VALUE ? "-" : String.valueOf(rank);
        }
        if (params.startsWith("player_team_rank")) {
            if (isDaily()) return "-";
            int rank = plugin.getRankManager().getPlayerTeamRank(offlinePlayer.getUniqueId());
            return rank <= 0 || rank == Integer.MAX_VALUE ? "-" : String.valueOf(rank);
        }

        // Placeholder is unknown by the Expansion
        return null;
    }

    private boolean isDaily() {
        return plugin.getDailyManager() != null && plugin.getDailyManager().isDailyLobby();
    }

    private String tabPrefix(OfflinePlayer player) {
        if (plugin.getGameManager().presence().presenceOf(player.getUniqueId()).external())
            return MessageConfig.legacyText("spectator.viewer-badge");
        if (isDaily()) {
            ArenaSlot<?> activeGame =
                    plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
            if (activeGame != null) {
                return ChampionshipTabText.gamePrefix(
                        MessageConfig.playerTextFormat(), activeGame.getGameTypeEnum().toString());
            }
            ChampionshipTeam team = visibleTeam(player);
            if (team != null)
                return ChampionshipTabText.bracketedPrefix(
                        MessageConfig.playerTextFormat(), team.getColoredName());
            ArenaSlot<?> area = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
            if (area == null)
                area = plugin.getGameManager().getSpectatorManager().areaOf(player.getUniqueId());
            String status =
                    area == null
                            ? ScoreMessages.PRESENTATION_DAILY_LOBBY
                            : ScoreMessages.PRESENTATION_DAILY_GAME.replace(
                                    "%game%", area.getGameTypeEnum().toString());
            return ChampionshipTabText.bracketedPrefix(MessageConfig.playerTextFormat(), status);
        }
        var format = MessageConfig.playerTextFormat();
        org.bukkit.entity.Player online = player.getPlayer();
        if (online != null && online.hasPermission("cc.admin")) {
            return ChampionshipTabText.bracketedPrefix(
                    format, LegacyText.translateColorCodes(format.adminLabel()));
        }
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        String name = team == null ? ScoreMessages.PLACEHOLDER_SPECTATOR : team.getColoredName();
        return ChampionshipTabText.bracketedPrefix(format, name);
    }

    private String tabNameColor(OfflinePlayer player) {
        var role =
                plugin.getGameManager().presence().presenceOf(player.getUniqueId()).displayRole();
        if (role.watching()) return LegacyText.translateLegacy(role.color().asHexString());
        ArenaSlot<?> area = plugin.getGameManager().getBasePlayerArea(player.getUniqueId());
        ChampionshipTeam team = visibleTeam(player);
        return ChampionshipTabText.playerNameColor(
                MessageConfig.playerTextFormat(),
                team == null ? null : team.getColorCode(),
                area != null && team != null);
    }

    /** Only sidelined competitors carry a suffix. External viewers have a dedicated prefix. */
    private String tabSuffix(OfflinePlayer player) {
        var reason = plugin.getGameManager().presence().presenceOf(player.getUniqueId()).sideline();
        return reason == null ? "" : SidelineLabels.tabSuffix(reason);
    }

    private String tabFooterStatus(OfflinePlayer player) {
        if (isDaily()) {
            ChampionshipTeam team = visibleTeam(player);
            if (team != null)
                return ChampionshipTabText.dailyTeamFooter(
                        ScoreMessages.PRESENTATION_TAB_DAILY_TEAM_FOOTER, team.getColoredName());
            DailyPlayerSnapshot snapshot =
                    plugin.getDailyManager().display().snapshot(player.getUniqueId());
            String game =
                    "-".equals(snapshot.activeGame())
                            ? snapshot.selectedGame()
                            : snapshot.activeGame();
            return ChampionshipTabText.currentGameFooter(
                    ScoreMessages.PRESENTATION_TAB_CURRENT_GAME_FOOTER, game);
        }
        ChampionshipTeam team = visibleTeam(player);
        String name = team == null ? ScoreMessages.PLACEHOLDER_SPECTATOR : team.getColoredName();
        return ChampionshipTabText.teamFooter(
                ScoreMessages.PRESENTATION_TAB_TEAM_FOOTER,
                name,
                plugin.getRankManager().getPlayerTeamPoints(player.getUniqueId()));
    }

    /** DAILY must never fall through to the player's persistent championship identity. */
    private ChampionshipTeam visibleTeam(OfflinePlayer player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        return isDaily() && !plugin.getTeamManager().isTransientTeam(team) ? null : team;
    }

    /**
     * DAILY placeholders only read immutable caches; no DB or mutable queue traversal occurs here.
     */
    private String daily(OfflinePlayer player, String key) {
        if (plugin.getDailyManager() == null) return safeDailyDefault(key);
        if ("mode".equals(key)) return plugin.getDailyManager().modeDisplay();
        if (key.startsWith("lb_")) return renderLeaderboard(key.substring(3));
        if (player == null) return safeDailyDefault(key);
        try {
            DailyPlayerSnapshot snapshot =
                    plugin.getDailyManager().display().snapshot(player.getUniqueId());
            return switch (key) {
                case "party_leader" -> snapshot.partyLeader();
                case "party_size" -> Integer.toString(snapshot.partySize());
                case "selected_game" -> snapshot.selectedGame();
                case "queue_state" -> snapshot.queueState();
                case "queue_players" -> Integer.toString(snapshot.queuePlayers());
                case "countdown" ->
                        snapshot.countdown() < 0 ? "-" : Integer.toString(snapshot.countdown());
                case "active_game" -> snapshot.activeGame();
                case "active_map" -> snapshot.activeMap();
                case "match_id" -> snapshot.matchId();
                case "games", "points", "best" -> renderDailyStat(player, key);
                default -> null;
            };
        } catch (RuntimeException exception) {
            return safeDailyDefault(key);
        }
    }

    private String renderLeaderboard(String request) {
        String field = "row";
        if (request.endsWith("_name")) {
            field = "name";
            request = request.substring(0, request.length() - 5);
        } else if (request.endsWith("_value")) {
            field = "value";
            request = request.substring(0, request.length() - 6);
        }
        int separator = request.lastIndexOf('_');
        if (separator < 1) return ScoreMessages.PLACEHOLDER_NONE;
        int rank;
        try {
            rank = Integer.parseInt(request.substring(separator + 1));
        } catch (NumberFormatException ignored) {
            return ScoreMessages.PLACEHOLDER_NONE;
        }
        String board = request.substring(0, separator);
        java.util.List<DailyLeaderboardEntry> entries =
                plugin.getDailyManager().statsManager().snapshot().leaderboard(board);
        if (rank < 1 || rank > entries.size()) {
            if ("row".equals(field))
                return LegacyText.translateColorCodes(
                        DailyMessages.DAILY_LEADERBOARD_EMPTY.replace(
                                "%rank%", Integer.toString(rank)));
            return ScoreMessages.PLACEHOLDER_NONE;
        }
        DailyLeaderboardEntry entry = entries.get(rank - 1);
        String value = formatBoardValue(board, entry);
        if ("name".equals(field)) return entry.name();
        if ("value".equals(field)) return value;
        String template =
                entry.duration()
                        ? DailyMessages.DAILY_LEADERBOARD_ROW_TIME
                        : DailyMessages.DAILY_LEADERBOARD_ROW_COUNT;
        return MessageTemplate.render(
                LegacyText.translateColorCodes(template),
                java.util.Map.of(
                        "%rank%",
                        Integer.toString(rank), "%player%", entry.name(), "%value%", value));
    }

    /**
     * Unified-metric boards format by metric kind (damage/percent/count); legacy boards by duration
     * flag.
     */
    private String formatBoardValue(String board, DailyLeaderboardEntry entry) {
        String normalized = board.toLowerCase(java.util.Locale.ROOT);
        for (DailyMetric metric : DailyMetric.values()) {
            String prefix = metric.name().toLowerCase(java.util.Locale.ROOT) + "_";
            if (normalized.equals(metric.boardId(null)) || normalized.startsWith(prefix + "map_")) {
                return DailyMetric.format(metric, entry.value(), entry.tieDurationMs());
            }
        }
        return entry.duration()
                ? DailyLeaderboardMenu.formatDuration((long) entry.value())
                : Long.toString(Math.round(entry.value()));
    }

    private String renderDailyStat(OfflinePlayer player, String key) {
        DailyStatSnapshot stat =
                plugin.getDailyManager().statsManager().snapshot().stat(player.getUniqueId(), null);
        return switch (key) {
            case "games" -> Long.toString(stat.gamesPlayed());
            default -> ScoreMessages.PLACEHOLDER_NONE;
        };
    }

    private String safeDailyDefault(String key) {
        return switch (key) {
            case "party_size", "queue_players", "games", "points", "best" -> "0";
            case "mode" -> DailyMessages.DAILY_MODE_CHAMPIONSHIP;
            default -> ScoreMessages.PLACEHOLDER_NONE;
        };
    }
}

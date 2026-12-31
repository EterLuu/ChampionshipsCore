package ink.ziip.championshipscore.games.world.presentation;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.core.presentation.text.SidelineLabels;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStyle;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation.Sideline;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.List;
import java.util.Map;

/** Freeze shared transport, menus, text and the selected game's scoreboard in one admission. */
public final class WorldPresentationFactory {
    private WorldPresentationFactory() {}

    public static Map<String, String> fields(
            RuntimePlugin plugin, GameTypeEnum game, GameRunMode runMode) {
        MessageService lang = MessageService.global();
        Map<String, String> messages = new java.util.LinkedHashMap<>();
        messages.putAll(MessageConfig.theme().attributes());
        messages.putAll(SpectatorStyle.snapshot(GuiConfig::text));
        messages.put(
                "spectator.view.slot",
                Integer.toString(GuiConfig.integer("spectator.hotbar.audience.slot", 3)));
        messages.put("duration.seconds", MessageConfig.codeText("presentation.duration.seconds"));
        messages.put(
                "duration.minutes-seconds",
                MessageConfig.codeText("presentation.duration.minutes-seconds"));
        messages.putAll(
                ink.ziip.championshipscore.core.gui.PlayerListMenuConfig.teammates()
                        .attributes(
                                ink.ziip.championshipscore.shared.presentation
                                        .PlayerListPresentation.TEAMMATE_PREFIX));
        messages.putAll(WorldSpectatorControlsConfig.snapshot().attributes());
        messages.putAll(
                ink.ziip.championshipscore.core.gui.PlayerListMenuConfig.spectatorPlayers()
                        .attributes(
                                ink.ziip.championshipscore.shared.presentation
                                        .PlayerListPresentation.SPECTATOR_PREFIX));
        messages.put("game.name", game.toString());
        messages.put("game.name-en", game.englishName());
        messages.put("game.preparation-countdown", GameMessages.GAME_PREPARATION_COUNT_DOWN);
        messages.put("game.introduction-title", GameMessages.GAME_INTRODUCTION_TITLE);
        messages.put(
                "game.introduction-subtitle",
                GameMessages.GAME_INTRODUCTION_SUBTITLE != null
                        ? GameMessages.GAME_INTRODUCTION_SUBTITLE
                        : "<muted>%game_en%");
        messages.put("game.start-countdown-title", GameMessages.GAME_START_COUNT_DOWN_TITLE);
        messages.put("game.start-countdown-subtitle", GameMessages.GAME_START_COUNT_DOWN_SUBTITLE);
        messages.put(
                WorldMatchPresentation.VIEWER_BADGE,
                MessageConfig.codeText("spectator.viewer-badge"));
        for (var status : Sideline.values()) {
            var reason =
                    switch (status) {
                        case WAITING -> SidelineReason.WAITING;
                        case ELIMINATED -> SidelineReason.ELIMINATED;
                    };
            messages.put(status.badgeKey(), SidelineLabels.badge(reason));
            messages.put(status.tabKey(), SidelineLabels.tabSuffix(reason));
            messages.put(
                    status.sidebarKey(), SidelineLabels.sidebarStatus(SidelineLabels.of(reason)));
        }
        boolean hasNextRound =
                runMode == GameRunMode.EVENT
                        && plugin.getScheduleManager() != null
                        && plugin.getScheduleManager().hasNextRound(game);
        messages.put(
                "game.completion-title",
                hasNextRound
                        ? GameMessages.GAME_ROUND_COMPLETE_TITLE
                        : GameMessages.GAME_ROUND_END_TITLE);
        messages.put(
                "game.completion-subtitle",
                hasNextRound
                        ? (GameMessages.GAME_ROUND_COMPLETE_SUBTITLE != null
                                ? GameMessages.GAME_ROUND_COMPLETE_SUBTITLE
                                : "<muted>Round Complete")
                        : GameMessages.GAME_ROUND_END_SUBTITLE);
        messages.put("papi.none", ScoreMessages.PLACEHOLDER_NONE);
        messages.put("papi.spectator", ScoreMessages.PLACEHOLDER_SPECTATOR);
        messages.putAll(MessageConfig.playerTextFormat().attributes());
        messages.put("presentation.daily-game", ScoreMessages.PRESENTATION_DAILY_GAME);
        messages.put("presentation.tab.team-footer", ScoreMessages.PRESENTATION_TAB_TEAM_FOOTER);
        messages.put(
                "presentation.tab.daily-team-footer",
                ScoreMessages.PRESENTATION_TAB_DAILY_TEAM_FOOTER);
        messages.put(
                "presentation.tab.current-game-footer",
                ScoreMessages.PRESENTATION_TAB_CURRENT_GAME_FOOTER);
        messages.put("chat.team.prefix", AdminMessages.CHAT_TEAM_PREFIX);
        messages.put("prefix", runMode == GameRunMode.DAILY ? DailyMessages.DAILY_PREFIX : "");
        messages.put("chat.team.usage", AdminMessages.CHAT_TEAM_USAGE);
        messages.put("chat.team.unavailable", AdminMessages.CHAT_TEAM_UNAVAILABLE);
        messages.put("sidebar.status.waiting", GameMessages.AREA_STATUS_WAITING);
        messages.put("sidebar.status.loading", GameMessages.AREA_STATUS_LOADING);
        messages.put("sidebar.status.preparation", GameMessages.AREA_STATUS_PREPARATION);
        messages.put("sidebar.status.countdown", GameMessages.AREA_STATUS_COUNTDOWN);
        messages.put("sidebar.status.progress", GameMessages.AREA_STATUS_PROGRESS);
        messages.put("sidebar.status.stopping", GameMessages.AREA_STATUS_STOPPING);
        messages.put("sidebar.status.end", GameMessages.AREA_STATUS_END);
        for (String key :
                List.of(
                        "worker.command.no-permission",
                        "worker.command.admin-stop-usage",
                        "worker.command.no-active-match",
                        "worker.command.event-active",
                        "worker.command.free-play-help",
                        "worker.command.admin-stop-help",
                        "worker.play.leave.not-playing",
                        "worker.play.leave.event-denied",
                        "worker.play.leave.daily-only",
                        "worker.play.leave.started",
                        "worker.admin.stop.no-active-match",
                        "worker.admin.stop.started",
                        "spectator.teleport.name",
                        "spectator.teleport.hint",
                        "spectator.teleport.menu_title",
                        "spectator.teleport.player",
                        "spectator.teleport.team",
                        "spectator.teleport.click",
                        "spectator.teleport.none",
                        "spectator.teleport.previous",
                        "spectator.teleport.next",
                        "spectator.teleport.page",
                        "spectator.teleport.close",
                        "spectator.speed.name",
                        "spectator.speed.faster",
                        "spectator.speed.slower",
                        "spectator.speed.feedback")) {
            messages.put(key, lang.frozenTemplate(key));
        }
        if (plugin.getSidebarManager() != null) {
            int currentRound =
                    runMode == GameRunMode.EVENT && plugin.getScheduleManager() != null
                            ? plugin.getScheduleManager().roundNumber(game)
                            : 0;
            int totalRounds =
                    runMode == GameRunMode.EVENT && plugin.getScheduleManager() != null
                            ? plugin.getScheduleManager().totalRounds(game)
                            : 0;
            messages.putAll(
                    plugin.getSidebarManager()
                            .worldWorkerPresentation(game, runMode, currentRound, totalRounds));
        }
        return messages;
    }
}

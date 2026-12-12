package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyManager;
import ink.ziip.championshipscore.api.game.bingo.card.CardSize;
import ink.ziip.championshipscore.api.game.bingo.config.BingoCardMenuConfig;
import ink.ziip.championshipscore.api.game.bingo.config.BingoConfig;
import ink.ziip.championshipscore.api.game.bingo.game.BingoRound;
import ink.ziip.championshipscore.api.game.bingo.task.TaskData;
import ink.ziip.championshipscore.api.game.bingo.util.MessageService;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.AdminMessages;
import ink.ziip.championshipscore.configuration.config.message.BingoMessages;
import ink.ziip.championshipscore.configuration.config.message.DailyMessages;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ScoreMessages;
import ink.ziip.championshipscore.protocol.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.BingoDimension;
import ink.ziip.championshipscore.protocol.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.BingoManifestHasher;
import ink.ziip.championshipscore.protocol.BingoPresentation;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.BingoScoringRules;
import ink.ziip.championshipscore.protocol.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Freezes Core's mutable roster/config/card state into one immutable remote-match manifest. */
public final class BingoManifestFactory {
    private final ChampionshipsCore plugin;

    public BingoManifestFactory(ChampionshipsCore plugin) {
        this.plugin = java.util.Objects.requireNonNull(plugin, "plugin");
    }

    public MatchManifest create(
            UUID matchId,
            long epoch,
            String workerId,
            BingoConfig config,
            GameRunMode runMode,
            List<ChampionshipTeam> teams,
            Set<UUID> spectators,
            boolean showIntroduction,
            BingoVariantRules variant) {
        long cardSeed =
                java.util.concurrent.ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        if (runMode != GameRunMode.DAILY
                && runMode != GameRunMode.TEST
                && runMode != GameRunMode.TEST_EVENT) variant = BingoVariantRules.FIXED_POINTS;
        CardSize cardSize =
                variant.remix() == BingoRemix.SPEEDRUN
                        ? CardSize.X3
                        : variant.remix() == BingoRemix.SCALE
                                ? (java.util.concurrent.ThreadLocalRandom.current().nextBoolean()
                                        ? CardSize.X3
                                        : CardSize.X4)
                                : CardSize.fromWidth(config.getCardWidth());
        Set<TaskData.TaskType> types =
                Set.of(
                        TaskData.TaskType.ITEM,
                        TaskData.TaskType.ITEM_SET,
                        TaskData.TaskType.ADVANCEMENT,
                        TaskData.TaskType.STATISTIC,
                        TaskData.TaskType.EVENT);
        if (variant.remix() == BingoRemix.FEAST) {
            types =
                    java.util.concurrent.ThreadLocalRandom.current().nextBoolean()
                            ? Set.of(TaskData.TaskType.ADVANCEMENT)
                            : Set.of(TaskData.TaskType.STATISTIC, TaskData.TaskType.EVENT);
        }
        Set<String> excludes = new java.util.HashSet<>();
        Map<String, Integer> caps = new java.util.HashMap<>(Map.of("kill", 2));
        if (variant.difficulty().maxEndTasks() == 0) excludes.add("dim:the_end");
        else if (variant.difficulty().maxEndTasks() > 0)
            caps.put("dim:the_end", variant.difficulty().maxEndTasks());
        if (variant.remix() == BingoRemix.UPGRADE) excludes.add("dim:the_end");
        BingoRound generated =
                new BingoRound(
                        cardSize,
                        cardSeed,
                        types,
                        excludes,
                        caps,
                        teams,
                        config.pointsArray(),
                        config.getLineBonus(),
                        config.getLineBonusMajorCount(),
                        config.getLineBonusMinor(),
                        variant);
        List<BingoTaskSpec> tasks = BingoTaskSpecMapper.toSpecs(generated.layout());
        BingoScoringRules scoring =
                new BingoScoringRules(
                        cardSize.size,
                        config.getPointsPerRank(),
                        config.getLineBonus(),
                        config.getLineBonusMajorCount(),
                        config.getLineBonusMinor(),
                        variant);
        org.bukkit.Location spectatorSpawn = config.getSpectatorSpawnPoint();
        org.bukkit.Location introductionSpawn =
                config.getIntroductionSpawnPoint() != null
                        ? config.getIntroductionSpawnPoint()
                        : spectatorSpawn;
        boolean daily = runMode == GameRunMode.DAILY;
        BingoRuntimeRules runtimeRules =
                new BingoRuntimeRules(
                        config.getPrepareTime(),
                        5,
                        daily ? 180 : config.getScatterRadius(),
                        daily ? 32 : 0,
                        daily ? 40 : config.getScatterMaxTries(),
                        180,
                        daily ? List.of() : config.getPermanentEffects(),
                        showIntroduction,
                        45,
                        config.getRules() == null ? List.of() : config.getRules(),
                        config.getIntroductionGameMode() == org.bukkit.GameMode.SPECTATOR
                                ? BingoIntroductionMode.SPECTATOR
                                : BingoIntroductionMode.ADVENTURE,
                        location(introductionSpawn),
                        location(spectatorSpawn),
                        presentation(runMode));

        List<TeamSnapshot> teamSnapshots = new ArrayList<>();
        List<PlayerSnapshot> participants = new ArrayList<>();
        for (int teamIndex = 0; teamIndex < teams.size(); teamIndex++) {
            ChampionshipTeam team = teams.get(teamIndex);
            // Runtime DAILY teams intentionally use negative Core-only IDs. The worker protocol
            // uses
            // a compact match-local namespace so those teams never need a persisted database ID.
            int protocolTeamId = team.getId() < 0 ? teamIndex : team.getId();
            List<UUID> members = team.getMembers().stream().sorted().toList();
            double teamPoints =
                    runMode == GameRunMode.EVENT ? plugin.getRankManager().getTeamPoints(team) : 0D;
            String displayName =
                    runMode == GameRunMode.DAILY
                            ? DailyManager.teamNameForColor(team.getColorName())
                            : team.getName();
            teamSnapshots.add(
                    new TeamSnapshot(
                            protocolTeamId,
                            displayName,
                            team.getColorName(),
                            team.getColorCode(),
                            members,
                            teamPoints));
            for (UUID member : members) {
                String username = plugin.getPlayerManager().getPlayerName(member);
                if (username == null || username.isBlank()) username = member.toString();
                double playerPoints =
                        runMode == GameRunMode.EVENT
                                ? plugin.getRankManager().getPlayerPoints(member)
                                : 0D;
                participants.add(
                        new PlayerSnapshot(
                                member,
                                username,
                                ParticipantRole.PLAYER,
                                protocolTeamId,
                                (daily
                                                || runMode == GameRunMode.TEST
                                                || runMode == GameRunMode.TEST_EVENT)
                                        && org.bukkit.Bukkit.getPlayer(member) != null,
                                playerPoints));
            }
        }
        spectators.stream()
                .sorted()
                .forEach(
                        uuid -> {
                            String username = plugin.getPlayerManager().getPlayerName(uuid);
                            if (username == null || username.isBlank()) username = uuid.toString();
                            double playerPoints =
                                    runMode == GameRunMode.EVENT
                                            ? plugin.getRankManager().getPlayerPoints(uuid)
                                            : 0D;
                            participants.add(
                                    new PlayerSnapshot(
                                            uuid,
                                            username,
                                            ParticipantRole.SPECTATOR,
                                            null,
                                            false,
                                            playerPoints));
                        });

        int duration =
                runMode == GameRunMode.DAILY
                        ? variant.durationSeconds(config.getTimer())
                        : config.getTimer();
        tasks.forEach(BingoContentCatalog.worker()::requireSupported);
        String configHash =
                BingoManifestHasher.hash(duration, cardSeed, scoring, runtimeRules, tasks);

        return new MatchManifest(
                ProtocolVersion.CURRENT,
                matchId,
                epoch,
                System.currentTimeMillis(),
                workerId,
                switch (runMode) {
                    case EVENT -> MatchRunMode.EVENT;
                    case DAILY -> MatchRunMode.DAILY;
                    case GAME -> MatchRunMode.GAME;
                    case TEST -> MatchRunMode.TEST;
                    case TEST_EVENT -> MatchRunMode.TEST_EVENT;
                },
                duration,
                cardSeed,
                configHash,
                scoring,
                runtimeRules,
                tasks,
                teamSnapshots,
                participants);
    }

    private BingoPresentation presentation(GameRunMode runMode) {
        MessageService lang = MessageService.global();
        Map<String, String> messages = new java.util.LinkedHashMap<>();
        messages.put("duration.seconds", MessageConfig.codeText("duration.seconds"));
        messages.put(
                "duration.minutes-seconds", MessageConfig.codeText("duration.minutes-seconds"));
        messages.putAll(
                ink.ziip.championshipscore.api.gui.PlayerListMenuConfig.teammates()
                        .attributes(
                                ink.ziip.championshipscore.shared.presentation
                                        .PlayerListPresentation.TEAMMATE_PREFIX));
        messages.putAll(
                ink.ziip.championshipscore.api.game.bingo.config.BingoSpectatorControlsConfig
                        .snapshot()
                        .attributes());
        messages.putAll(BingoCardMenuConfig.snapshot().attributes());
        messages.putAll(BingoCardMenuConfig.taskSnapshot().attributes());
        messages.putAll(
                ink.ziip.championshipscore.api.gui.PlayerListMenuConfig.spectatorPlayers()
                        .attributes(
                                ink.ziip.championshipscore.shared.presentation
                                        .PlayerListPresentation.SPECTATOR_PREFIX));
        messages.put("game.name", GameTypeEnum.Bingo.toString());
        messages.put("game.preparation-countdown", GameMessages.GAME_PREPARATION_COUNT_DOWN);
        messages.put("game.introduction-title", GameMessages.GAME_INTRODUCTION_TITLE);
        messages.put("game.start-countdown-title", GameMessages.GAME_START_COUNT_DOWN_TITLE);
        messages.put("game.start-countdown-subtitle", GameMessages.GAME_START_COUNT_DOWN_SUBTITLE);
        messages.put("game.start-action-bar", GameMessages.GAME_START_ACTION_BAR);
        messages.put("game.end-action-bar", GameMessages.GAME_END_ACTION_BAR);
        boolean hasNextRound =
                runMode == GameRunMode.EVENT
                        && plugin.getScheduleManager() != null
                        && plugin.getScheduleManager().hasNextRound(GameTypeEnum.Bingo);
        messages.put(
                "game.completion-title",
                hasNextRound
                        ? GameMessages.GAME_ROUND_COMPLETE_TITLE
                        : GameMessages.GAME_ROUND_END_TITLE);
        messages.put("bingo.start-preparation", BingoMessages.BINGO_START_PREPARATION);
        messages.put("bingo.start-preparation-title", BingoMessages.BINGO_START_PREPARATION_TITLE);
        messages.put(
                "bingo.start-preparation-subtitle", BingoMessages.BINGO_START_PREPARATION_SUBTITLE);
        messages.put("bingo.game-start", BingoMessages.BINGO_GAME_START);
        messages.put("bingo.game-start-title", BingoMessages.BINGO_GAME_START_TITLE);
        messages.put("bingo.game-start-subtitle", BingoMessages.BINGO_GAME_START_SUBTITLE);
        messages.put("bingo.game-end", BingoMessages.BINGO_GAME_END);
        messages.put("bingo.game-end-title", BingoMessages.BINGO_GAME_END_TITLE);
        messages.put("bingo.game-end-subtitle", BingoMessages.BINGO_GAME_END_SUBTITLE);
        messages.put("bingo.timer", BingoMessages.BINGO_ACTION_BAR_COUNT_DOWN);
        messages.put("bingo.timer-pvp", BingoMessages.BINGO_ACTION_BAR_COUNT_DOWN_PVP);
        messages.put(
                "bingo.timer-protection", BingoMessages.BINGO_ACTION_BAR_COUNT_DOWN_PROTECTION);
        messages.put("bingo.pvp-protection", BingoMessages.BINGO_PVP_PROTECTION);
        messages.put("bingo.pvp-active", BingoMessages.BINGO_PVP_ACTIVE);
        messages.put("bingo.pvp-countdown", BingoMessages.BINGO_PVP_START_COUNT_DOWN);
        messages.put("bingo.pvp-started", BingoMessages.BINGO_PVP_STARTED);
        messages.put("bingo.task-completed", BingoMessages.BINGO_TASK_COMPLETED);
        messages.put("bingo.game-winner", BingoMessages.BINGO_GAME_WINNER);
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
                        "card.title",
                        "card.win_hint",
                        "card.map_name",
                        "card.spectator_map_name",
                        "card.map_hint",
                        "card.completed_by",
                        "card.completed_at",
                        "card.occupied_by",
                        "compass.item_name",
                        "compass.item_hint",
                        "compass.menu_title",
                        "compass.teammate_hint",
                        "compass.no_teammates",
                        "compass.target_offline",
                        "compass.teleport_success",
                        "remix.blind-revealed",
                        "remix.finale-locked",
                        "remix.variation-refreshed",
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
                        "spectator.speed.feedback",
                        "board.title",
                        "board.separator",
                        "board.current_game",
                        "board.current_status",
                        "board.remaining_time",
                        "board.status_waiting",
                        "board.status_preparing",
                        "board.status_finished",
                        "board.teams_header",
                        "board.team_score",
                        "board.own_team_score",
                        "board.footer")) {
            messages.put(key, lang.tr(key));
        }
        if (plugin.getSidebarManager() != null) {
            messages.putAll(plugin.getSidebarManager().bingoWorkerPresentation());
        }
        if (runMode == GameRunMode.DAILY) {
            messages.put(
                    "sidebar.ranking-line",
                    MessageConfig.codeText("bingo-manifest-factory.presentation-1"));
            messages.put(
                    "sidebar.own-ranking-line",
                    MessageConfig.codeText("bingo-manifest-factory.presentation-2"));
        }
        return new BingoPresentation(messages);
    }

    private static BingoLocationSnapshot location(org.bukkit.Location location) {
        if (location == null || location.getWorld() == null) return null;
        BingoDimension dimension =
                switch (location.getWorld().getEnvironment()) {
                    case NETHER -> BingoDimension.NETHER;
                    case THE_END -> BingoDimension.THE_END;
                    default -> BingoDimension.OVERWORLD;
                };
        return new BingoLocationSnapshot(
                dimension,
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch());
    }
}

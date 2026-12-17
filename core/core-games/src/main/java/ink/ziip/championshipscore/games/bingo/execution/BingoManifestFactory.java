package ink.ziip.championshipscore.games.bingo.execution;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.BingoMessages;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.daily.DailyTeams;
import ink.ziip.championshipscore.core.presentation.bingo.BingoRuleText;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.games.bingo.config.BingoCardMenuConfig;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.game.BingoRoundPlan;
import ink.ziip.championshipscore.games.bingo.task.GameTask;
import ink.ziip.championshipscore.games.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.protocol.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.BingoDeck;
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
import ink.ziip.championshipscore.protocol.RemixSchedule;
import ink.ziip.championshipscore.protocol.TeamSnapshot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Freezes Core's mutable roster/config/card state into one immutable remote-match manifest. */
public final class BingoManifestFactory {
    private final RuntimePlugin plugin;

    public BingoManifestFactory(RuntimePlugin plugin) {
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
        var plan =
                BingoRoundPlan.create(
                        plugin.getGameManager().manager(GameModule.BINGO).taskGenerator(),
                        config,
                        runMode,
                        variant,
                        teams);
        var generated = plan.round();
        variant = generated.variant();
        long cardSeed = plan.seed();
        var cardSize = generated.size();
        var settings = config.games().bingo();
        BingoScoringRules scoring =
                new BingoScoringRules(
                        cardSize.size,
                        settings.scoring().pointsPerRank(),
                        settings.scoring().lineBonus(),
                        settings.scoring().lineBonusMajorCount(),
                        settings.scoring().lineBonusMinor(),
                        variant);
        org.bukkit.Location spectatorSpawn = config.getSpectatorSpawnPoint();
        org.bukkit.Location introductionSpawn =
                config.getIntroductionSpawnPoint() != null
                        ? config.getIntroductionSpawnPoint()
                        : spectatorSpawn;
        boolean daily = runMode == GameRunMode.DAILY;
        BingoRuntimeRules runtimeRules =
                new BingoRuntimeRules(
                        config.startRules(runMode),
                        showIntroduction,
                        BingoConfig.INTRODUCTION_SECONDS,
                        plugin.getConfigurationManager()
                                .introductions()
                                .sections(GameTypeEnum.Bingo),
                        config.getIntroductionGameMode() == org.bukkit.GameMode.SPECTATOR
                                ? BingoIntroductionMode.SPECTATOR
                                : BingoIntroductionMode.ADVENTURE,
                        location(introductionSpawn),
                        location(spectatorSpawn),
                        presentation(runMode, variant));

        List<TeamSnapshot> teamSnapshots = new ArrayList<>();
        List<PlayerSnapshot> participants = new ArrayList<>();
        for (int teamIndex = 0; teamIndex < teams.size(); teamIndex++) {
            ChampionshipTeam team = teams.get(teamIndex);
            // Runtime DAILY teams intentionally use negative Core-only IDs. The worker protocol
            // uses
            // a compact match-local namespace so those teams never need a persisted database ID.
            int protocolTeamId = BingoTeamAdapter.scoringId(team, teamIndex);
            List<UUID> members = team.getMembers().stream().sorted().toList();
            double teamPoints =
                    runMode == GameRunMode.EVENT ? plugin.getRankManager().getTeamPoints(team) : 0D;
            String displayName =
                    runMode == GameRunMode.DAILY
                            ? DailyTeams.teamNameForColor(team.getColorName())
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

        int duration = plan.duration();
        var deck = freezeDeck(generated, teams, duration, BingoTaskSpecMapper::toSpecs);
        deck.layouts()
                .flatMap(List::stream)
                .forEach(BingoContentCatalog.worker()::requireSupported);
        String configHash =
                BingoManifestHasher.hash(duration, cardSeed, scoring, runtimeRules, deck);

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
                deck,
                teamSnapshots,
                participants);
    }

    public static BingoDeck freezeDeck(
            BingoRound round,
            List<ChampionshipTeam> teams,
            int duration,
            java.util.function.Function<List<GameTask>, List<BingoTaskSpec>> mapper) {
        var base = mapper.apply(round.layout());
        Map<Integer, List<BingoTaskSpec>> teamCards = new java.util.HashMap<>();
        Map<UUID, List<BingoTaskSpec>> playerCards = new java.util.HashMap<>();
        List<List<BingoTaskSpec>> batches = new ArrayList<>();
        if (round.isDifferential()) {
            for (int i = 0; i < teams.size(); i++) {
                var team = teams.get(i);
                teamCards.put(
                        BingoTeamAdapter.scoringId(team, i),
                        mapper.apply(round.cardFor(team).orElseThrow().getTasks()));
                for (var id : team.getMembers())
                    playerCards.put(
                            id,
                            mapper.apply(round.cardForPlayer(id, team).orElseThrow().getTasks()));
            }
        }
        if (round.variant().remix() == BingoRemix.VARIATION)
            for (int i = 0; i < RemixSchedule.variationCount(duration); i++)
                batches.add(mapper.apply(round.variationBatch(i)));
        return new BingoDeck(base, teamCards, playerCards, batches);
    }

    BingoPresentation presentation(GameRunMode runMode, BingoVariantRules variant) {
        MessageService lang = MessageService.global();
        Map<String, String> messages = new java.util.LinkedHashMap<>();
        messages.putAll(MessageConfig.theme().attributes());
        messages.put("card.win_hint", BingoRuleText.winHint(lang, variant));
        messages.put("duration.seconds", MessageConfig.codeText("presentation.duration.seconds"));
        messages.put(
                "duration.minutes-seconds",
                MessageConfig.codeText("presentation.duration.minutes-seconds"));
        messages.putAll(
                ink.ziip.championshipscore.core.gui.PlayerListMenuConfig.teammates()
                        .attributes(
                                ink.ziip.championshipscore.shared.presentation
                                        .PlayerListPresentation.TEAMMATE_PREFIX));
        messages.putAll(
                ink.ziip.championshipscore.games.bingo.config.BingoSpectatorControlsConfig
                        .snapshot()
                        .attributes());
        messages.putAll(BingoCardMenuConfig.snapshot().attributes());
        messages.putAll(BingoCardMenuConfig.taskSnapshot().attributes());
        messages.putAll(
                ink.ziip.championshipscore.core.gui.PlayerListMenuConfig.spectatorPlayers()
                        .attributes(
                                ink.ziip.championshipscore.shared.presentation
                                        .PlayerListPresentation.SPECTATOR_PREFIX));
        messages.put("game.name", GameTypeEnum.Bingo.toString());
        messages.put("game.name-en", GameTypeEnum.Bingo.englishName());
        messages.put("game.preparation-countdown", GameMessages.GAME_PREPARATION_COUNT_DOWN);
        messages.put("game.introduction-title", GameMessages.GAME_INTRODUCTION_TITLE);
        messages.put(
                "game.introduction-subtitle",
                GameMessages.GAME_INTRODUCTION_SUBTITLE != null
                        ? GameMessages.GAME_INTRODUCTION_SUBTITLE
                        : "<muted>%game_en%");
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
        messages.put(
                "game.completion-subtitle",
                hasNextRound
                        ? (GameMessages.GAME_ROUND_COMPLETE_SUBTITLE != null
                                ? GameMessages.GAME_ROUND_COMPLETE_SUBTITLE
                                : "<muted>Round Complete")
                        : GameMessages.GAME_ROUND_END_SUBTITLE);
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
        messages.put("bingo.task-progress", MessageConfig.codeText("games.Bingo.task-progress"));
        messages.put("bingo.pvp-started", BingoMessages.BINGO_PVP_STARTED);
        messages.put("bingo.task-completed", BingoMessages.BINGO_TASK_COMPLETED);
        messages.put(
                "bingo.line-completed",
                MessageConfig.codeText("games.Bingo.line-complete", "%team%", "%points%"));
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
            messages.put(key, lang.frozenTemplate(key));
        }
        if (plugin.getSidebarManager() != null) {
            int currentRound =
                    runMode == GameRunMode.EVENT && plugin.getScheduleManager() != null
                            ? plugin.getScheduleManager().roundNumber(GameTypeEnum.Bingo)
                            : 0;
            int totalRounds =
                    runMode == GameRunMode.EVENT && plugin.getScheduleManager() != null
                            ? plugin.getScheduleManager().totalRounds(GameTypeEnum.Bingo)
                            : 0;
            messages.putAll(
                    plugin.getSidebarManager()
                            .bingoWorkerPresentation(runMode, currentRound, totalRounds));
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

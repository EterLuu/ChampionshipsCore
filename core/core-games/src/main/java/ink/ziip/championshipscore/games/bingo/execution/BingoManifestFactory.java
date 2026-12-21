package ink.ziip.championshipscore.games.bingo.execution;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.BingoMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.queue.DailyTeams;
import ink.ziip.championshipscore.core.presentation.bingo.BingoRuleText;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.games.bingo.config.BingoCardMenuConfig;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.game.BingoRoundPlan;
import ink.ziip.championshipscore.games.bingo.task.GameTask;
import ink.ziip.championshipscore.games.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoDimension;
import ink.ziip.championshipscore.protocol.bingo.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.bingo.BingoManifestHasher;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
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
                        SpectatorStateService.isSpectatorMode(config.getIntroductionGameMode())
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
                        participants)
                .withWorldBorder(config.worldBorder());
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

    public WorldMatchPresentation presentation(GameRunMode runMode, BingoVariantRules variant) {
        MessageService lang = MessageService.global();
        Map<String, String> messages =
                ink.ziip.championshipscore.games.world.presentation.WorldPresentationFactory.fields(
                        plugin, GameTypeEnum.Bingo, runMode);
        messages.put("card.win_hint", BingoRuleText.winHint(lang, variant));
        messages.putAll(BingoCardMenuConfig.snapshot().attributes());
        messages.putAll(BingoCardMenuConfig.taskSnapshot().attributes());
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
        return new WorldMatchPresentation(messages);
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

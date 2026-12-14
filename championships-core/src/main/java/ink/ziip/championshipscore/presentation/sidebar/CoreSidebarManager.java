package ink.ziip.championshipscore.presentation.sidebar;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.api.ChampionshipPermissions;
import ink.ziip.championshipscore.api.daily.DailyPlayerSnapshot;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxMatch;
import ink.ziip.championshipscore.api.game.bingo.game.BingoRound;
import ink.ziip.championshipscore.api.game.bingo.runtime.BingoArea;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.api.game.frostbite.runtime.FrostbiteArea;
import ink.ziip.championshipscore.api.game.frostbiteconquest.runtime.ConquestArea;
import ink.ziip.championshipscore.api.game.hotycodydusky.runtime.HotyCodyDuskyTeamArea;
import ink.ziip.championshipscore.api.game.iamnotarobot.runtime.RobotArea;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.api.game.lasershowdown.runtime.LaserShowdownTeamArea;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.parkourtag.runtime.ParkourTagArea;
import ink.ziip.championshipscore.api.game.parkourtag.runtime.ParkourTagMatch;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.SharedSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.RankingWindow;

import me.clip.placeholderapi.PlaceholderAPI;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Level;

/** Owns selection, rendering and cleanup for every Core-side sidebar. */
public final class CoreSidebarManager extends BaseManager implements Listener {
    private final Map<UUID, RenderedSidebar> rendered = new LinkedHashMap<>();
    private volatile SidebarConfiguration configuration;
    private SharedSidebar sidebar;
    private BukkitTask refreshTask;
    private BukkitTask invalidationTask;
    private Map<String, List<MapDescriptor>> batchWorldIndex;
    private boolean refreshingBatch;

    public CoreSidebarManager(ChampionshipsCore plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        File file = new File(plugin.getDataFolder(), "scoreboards.yml");
        if (!file.isFile()) plugin.saveResource("scoreboards.yml", false);
        reload();
        SidebarConfiguration config = configuration;
        Component initialTitle =
                config == null ? Component.empty() : LegacyText.component(config.lobby().title());
        sidebar =
                new SharedSidebar(
                        "cc_sidebar",
                        initialTitle,
                        warning ->
                                plugin.getLogger()
                                        .warning(
                                                LogText.formatModuleLog(
                                                        "Sidebar",
                                                        MessageConfig.codeText(
                                                                "core-sidebar-manager.load-1"),
                                                        warning)));
        Bukkit.getPluginManager().registerEvents(this, plugin);
        scheduleRefresh();
        refreshAll();
    }

    @Override
    public void unload() {
        cancelInvalidation();
        if (refreshTask != null) refreshTask.cancel();
        refreshTask = null;
        HandlerList.unregisterAll(this);
        rendered.clear();
        if (sidebar != null) sidebar.hideAll();
        sidebar = null;
    }

    /**
     * Atomically replaces the active snapshot; malformed edits leave the last good configuration
     * live.
     */
    public boolean reload() {
        File file = new File(plugin.getDataFolder(), "scoreboards.yml");
        try {
            SidebarConfiguration loaded = SidebarConfiguration.load(file);
            configuration = loaded;
            rendered.clear();
            if (sidebar != null && !loaded.enabled()) sidebar.hideAll();
            if (sidebar != null) scheduleRefresh();
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "Sidebar",
                                    MessageConfig.codeText("core-sidebar-manager.reload-1"),
                                    MessageConfig.codeText("core-sidebar-manager.reload-3")));
            return true;
        } catch (RuntimeException exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "Sidebar",
                                    MessageConfig.codeText("core-sidebar-manager.reload-1"),
                                    MessageConfig.codeText(
                                            "core-sidebar-manager.reload-2",
                                            exception.getMessage())),
                            exception);
            return false;
        }
    }

    public Map<String, String> bingoWorkerPresentation() {
        SidebarConfiguration config = configuration;
        return config == null ? Map.of() : config.bingoWorkerFields();
    }

    public Map<String, String> bingoWorkerPresentation(
            GameRunMode runMode, int currentRound, int totalRounds) {
        SidebarConfiguration config = configuration;
        if (config == null) return Map.of();
        LinkedHashMap<String, String> fields = new LinkedHashMap<>(config.bingoWorkerFields());
        fields.put(
                "sidebar.round-line", formatRoundLine(config, runMode, currentRound, totalRounds));
        if (runMode == GameRunMode.DAILY) {
            fields.put(
                    "sidebar.ranking-line",
                    config.value(
                            "ranking.bingo-daily-row",
                            MessageConfig.codeText(
                                    "core-sidebar-manager.render-local-bingo-ranking-2")));
            fields.put(
                    "sidebar.own-ranking-line",
                    config.value(
                            "ranking.bingo-daily-own-row",
                            MessageConfig.codeText(
                                    "core-sidebar-manager.render-local-bingo-ranking-3")));
        }
        return Map.copyOf(fields);
    }

    /** Explicit invalidation hook used by game and prepare lifecycle transitions. */
    public void invalidate(@NotNull Player player) {
        rendered.remove(player.getUniqueId());
        if (player.isOnline()) refresh(player);
    }

    public void invalidateAll() {
        if (invalidationTask != null
                || sidebar == null
                || !plugin.isEnabled()
                || plugin.getServer() == null) return;
        SharedSidebar owner = sidebar;
        invalidationTask =
                plugin.getServer()
                        .getScheduler()
                        .runTask(
                                plugin,
                                () -> {
                                    if (sidebar != owner) return;
                                    invalidationTask = null;
                                    if (plugin.isEnabled()) {
                                        rendered.clear();
                                        refreshAll();
                                    }
                                });
    }

    private void cancelInvalidation() {
        if (invalidationTask != null) invalidationTask.cancel();
        invalidationTask = null;
    }

    private void scheduleRefresh() {
        if (refreshTask != null) refreshTask.cancel();
        SidebarConfiguration config = configuration;
        if (config == null || !config.enabled() || !plugin.isEnabled()) return;
        refreshTask =
                Bukkit.getScheduler()
                        .runTaskTimer(plugin, this::refreshAll, 1L, config.updateIntervalTicks());
    }

    private void refreshAll() {
        // A periodic refresh can satisfy an invalidation queued for the same tick.
        if (invalidationTask != null) {
            cancelInvalidation();
            rendered.clear();
        }
        refreshingBatch = true;
        batchWorldIndex = null;
        try {
            plugin.getServer().getOnlinePlayers().forEach(this::refresh);
        } finally {
            refreshingBatch = false;
            batchWorldIndex = null;
        }
    }

    private void refresh(Player player) {
        SharedSidebar target = sidebar;
        SidebarConfiguration config = configuration;
        if (target == null || config == null || !config.enabled() || !player.isOnline()) {
            hide(player);
            return;
        }
        RenderedSidebar next = render(player, config);
        RenderedSidebar previous = rendered.get(player.getUniqueId());
        if (next.equals(previous) && target.isShown(player)) return;
        if (!target.isShown(player)) {
            target.show(player);
            if (!target.isShown(player)) return;
        }
        target.render(player, next.title(), next.lines());
        rendered.put(player.getUniqueId(), next);
    }

    record GameView(BaseGameInstance instance, boolean spectator) {}

    GameView gameView(UUID id) {
        var games = plugin.getGameManager();
        var spectators = games.getSpectatorManager();
        boolean spectator = spectators.isGameSpectator(id);
        var instance = spectator ? spectators.areaOf(id) : games.getBasePlayerArea(id);
        return new GameView(instance, spectator);
    }

    private RenderedSidebar render(Player player, SidebarConfiguration config) {
        var view = gameView(player.getUniqueId());
        if (view.instance() != null)
            return renderGame(player, view.instance(), view.spectator(), config);

        PrepareSession session = plugin.getPrepareSessionManager().getSession(player);
        if (session != null) return renderEdit(player, session, config);

        if (plugin.getDailyManager() != null && plugin.getDailyManager().isDailyLobby()) {
            DailyPlayerSnapshot daily =
                    plugin.getDailyManager().display().snapshot(player.getUniqueId());
            Map<String, String> values = new LinkedHashMap<>();
            values.put("daily.party-leader", daily.partyLeader());
            values.put("daily.party-size", Integer.toString(daily.partySize()));
            values.put(
                    "daily.selected-game",
                    "-".equals(daily.selectedGame())
                            ? MessageConfig.codeText("ux-p1.daily-lobby-idle-hint")
                            : daily.selectedGame());
            values.put("daily.queue-state", daily.queueState());
            values.put("daily.queue-players", Integer.toString(daily.queuePlayers()));
            values.put(
                    "daily.countdown",
                    daily.countdown() < 0
                            ? "-"
                            : ink.ziip.championshipscore.presentation.text.CoreMessages.bossBarTime(
                                    daily.countdown()));
            return renderTemplate(player, config.dailyLobby(), values);
        }

        List<MapDescriptor> maps = mapsIn(player.getWorld());
        if (player.hasPermission(ChampionshipPermissions.ADMIN) && !maps.isEmpty()) {
            return renderMapStatus(player, maps, config);
        }
        return renderTemplate(player, config.lobby(), Map.of());
    }

    private RenderedSidebar renderGame(
            Player player,
            BaseGameInstance instance,
            boolean spectator,
            SidebarConfiguration config) {
        SidebarConfiguration.GameTemplate game = config.game(instance.getGameTypeEnum());
        SidebarConfiguration.Template template =
                game.templateFor(instance.getGameConfig().getConfigName());
        Map<String, String> values = new LinkedHashMap<>();
        values.put("game.name", instance.getGameTypeEnum().toString());
        values.put("game.map", Objects.toString(instance.getGameConfig().getConfigName(), "-"));
        values.put("game.world", Objects.toString(instance.getWorldName(), "-"));
        values.put("game.status", formatGameStatus(config, instance));
        String viewerRole =
                spectator
                        ? config.value(
                                "game.role-spectator",
                                MessageConfig.codeText("core-sidebar-manager.render-game-2"))
                        : config.value(
                                "game.role-participant",
                                MessageConfig.codeText("core-sidebar-manager.render-game-1"));
        String roundLine = formatRoundLine(config, instance);
        if (spectator && !viewerRole.isBlank()) {
            roundLine =
                    roundLine
                            + " "
                            + MessageConfig.codeText("ux-p1.spectator-status-tag", viewerRole);
        }
        values.put("game.round-line", roundLine);
        values.put("game.run-mode", instance.getRunMode().name());
        values.put("game.instance", Integer.toString(instance.getCopyIndex() + 1));
        values.put("viewer.role", viewerRole);
        // A spectator may still have a persistent team assignment from the lobby or a previous
        // round.  Treat the view as neutral so the sidebar does not highlight that stale team.
        ChampionshipTeam viewerTeam =
                spectator ? null : plugin.getTeamManager().getTeamByPlayer(player);
        values.put(
                "viewer.team",
                viewerTeam == null
                        ? config.value(
                                "game.spectator",
                                MessageConfig.codeText("core-sidebar-manager.render-game-3"))
                        : viewerTeam.getColoredName());
        if (instance instanceof BattleBoxArea area) {
            BattleBoxMatch match = area.currentMatch();
            putMatchup(
                    config,
                    values,
                    match == null ? null : match.getRight(),
                    match == null ? null : match.getLeft());
        } else if (instance instanceof ParkourTagArea area) {
            ParkourTagMatch match = area.currentMatch();
            putMatchup(
                    config,
                    values,
                    match == null ? null : match.getRight(),
                    match == null ? null : match.getLeft());
        }
        putGameValues(config, values, instance, player.getUniqueId(), spectator);

        boolean blankRoundLine = values.getOrDefault("game.round-line", "").isBlank();
        int effectiveTemplateLines =
                template.lines().size()
                        - (blankRoundLine && template.lines().contains("{game.round-line}")
                                ? 1
                                : 0);
        int rankingLimit = Math.max(1, Math.min(8, 16 - effectiveTemplateLines));
        List<String> lines = new ArrayList<>();
        for (String raw : template.lines()) {
            if ("{game.round-line}".equals(raw) && blankRoundLine) continue;
            if ("{hoty.holders}".equals(raw) && instance instanceof HotyCodyDuskyTeamArea hoty) {
                UUID viewer = player.getUniqueId();
                lines.addAll(
                        holderRows(
                                hoty.getCodyHolders(viewer),
                                viewer,
                                effectiveTemplateLines,
                                id -> {
                                    var team = plugin.getTeamManager().getTeamByPlayer(id);
                                    return "  "
                                            + (team == null ? "&#ededed" : team.getColorCode())
                                            + plugin.getPlayerManager().getPlayerName(id);
                                }));
                continue;
            }
            if ("{ranking}".equals(raw) && instance instanceof ConquestArea conquest) {
                lines.addAll(
                        renderLocalConquestRanking(
                                config, conquest, game, viewerTeam, rankingLimit));
                continue;
            }
            if ("{ranking}".equals(raw) && instance instanceof BingoArea bingo) {
                lines.addAll(
                        renderLocalBingoRanking(config, bingo, game, viewerTeam, rankingLimit));
                continue;
            }
            if ("{ranking}".equals(raw)
                    && instance instanceof LaserShowdownTeamArea lasershowdown) {
                lines.addAll(
                        renderLocalLaserShowdownRanking(
                                config, lasershowdown, game, viewerTeam, rankingLimit));
                continue;
            }
            String line = raw;
            if (instance instanceof BingoArea bingo) {
                BingoRound round = bingo.getRound();
                int tasks =
                        viewerTeam == null || round == null ? 0 : round.completedCount(viewerTeam);
                line = line.replace("{viewer.tasks}", Integer.toString(tasks));
            }
            lines.add(line);
        }
        return renderRaw(player, template.title(), lines, values, config.papiFallback());
    }

    static List<String> holderRows(
            List<UUID> holders, UUID viewer, int templateSize, Function<UUID, String> displayName) {
        if (holders.isEmpty()) return List.of(MessageConfig.codeText("hoty-items.holders-none"));
        // The template already counts the one line which the names replace.
        int slots = Math.max(1, Math.min(5, 16 - templateSize));
        int visible = holders.size() <= slots ? holders.size() : slots - 1;
        List<String> rows = new ArrayList<>(slots);
        holders.stream()
                .sorted(
                        Comparator.comparing((UUID id) -> !id.equals(viewer))
                                .thenComparing(Comparator.naturalOrder()))
                .limit(visible)
                .map(displayName)
                .forEach(rows::add);
        if (visible < holders.size())
            rows.add(MessageConfig.codeText("hoty-items.more-holders", holders.size() - visible));
        return rows;
    }

    private static void putMatchup(
            SidebarConfiguration config,
            Map<String, String> values,
            ChampionshipTeam right,
            ChampionshipTeam left) {
        String undecided =
                config.value(
                        "match.undecided",
                        MessageConfig.codeText("core-sidebar-manager.put-matchup-1"));
        values.put("match.right", right == null ? undecided : right.getColoredName());
        values.put("match.left", left == null ? undecided : left.getColoredName());
    }

    static void putGameValues(
            SidebarConfiguration config,
            Map<String, String> values,
            BaseGameInstance instance,
            UUID viewer,
            boolean spectator) {
        if (instance instanceof RobotArea area) {
            values.put("robot.room", spectator ? "—" : area.roomName(viewer));
            values.put("robot.timer", Integer.toString(area.getTimer()));
        } else if (instance instanceof RiptideRushArea area) {
            values.put("riptide.progress", area.getCourseProgressPercent() + "%");
            values.put("riptide.alive", Integer.toString(area.getSurvivedPlayerNums()));
            String key = area.getCurrentChallengeKey();
            values.put(
                    "riptide.challenge",
                    config.value("riptide.challenge." + key, "-")
                            .replace("{round}", area.getColorFloorRoundProgress()));
        } else if (instance instanceof ConquestArea area) {
            values.put("conquest.score", area.teamScore(viewer));
            values.put("conquest.state", area.playerState(viewer));
            values.put("conquest.round", Integer.toString(area.roundNumber()));
            values.put("conquest.rounds", area.isFormalEventRun() ? "3" : "1");
            values.put("conquest.next", area.nextEventLine());
        } else if (instance instanceof FrostbiteArea area) {
            values.put(
                    "frostbite.kills",
                    spectator ? "-" : Integer.toString(area.getPlayerKills(viewer)));
            String key = spectator ? "spectator" : area.getPlayerStateKey(viewer);
            values.put("frostbite.state", config.value("frostbite.state." + key, "-"));
        } else if (instance
                instanceof
                ink.ziip.championshipscore.api.game.sulfursoccer.runtime.SulfurSoccerArea area) {
            putMatchup(
                    config,
                    values,
                    area.getRightChampionshipTeam(),
                    area.getLeftChampionshipTeam());
            values.put("sulfursoccer.right-goals", Integer.toString(area.getRightGoals()));
            values.put("sulfursoccer.left-goals", Integer.toString(area.getLeftGoals()));
            values.put(
                    "sulfursoccer.target", Integer.toString(area.getGameConfig().getGoalsToWin()));
            values.put("sulfursoccer.state", area.getStateText());
        } else if (instance instanceof HotyCodyDuskyTeamArea area) {
            String phaseKey = area.getSidebarPhaseKey();
            values.put(
                    "hoty.phase",
                    config.value("hoty.phase." + phaseKey, "-")
                            .replace("{wave}", Integer.toString(area.getWaveNumber())));
            String stateKey = area.getSidebarStateKey(viewer, spectator);
            values.put("hoty.state", config.value("hoty.state." + stateKey, "-"));
            values.put("hoty.skill", area.getSidebarSkillDisplay(viewer, spectator));
            values.put("hoty.holder-count", Integer.toString(area.getCodyHolders(viewer).size()));
            values.put("hoty.alive-players", Integer.toString(area.getSurvivedPlayerNums()));
            values.put("hoty.alive-teams", Integer.toString(area.getSurvivedTeamNums()));
        } else if (instance instanceof LaserBoxArea area) {
            putMatchup(
                    config,
                    values,
                    area.getRightChampionshipTeam(),
                    area.getLeftChampionshipTeam());
            values.put("laserbox.right-progress", Integer.toString(area.getRightProgress()));
            values.put("laserbox.left-progress", Integer.toString(area.getLeftProgress()));
            values.put(
                    "laserbox.kills",
                    spectator ? "-" : Integer.toString(area.getPlayerKills(viewer)));
        }
    }

    private static String formatGameStatus(SidebarConfiguration config, BaseGameInstance instance) {
        if (instance.isIntroductionPhase()) {
            return instance.isInteractiveIntroductionPhase()
                    ? config.value(
                            "game.status.interactive-intro",
                            MessageConfig.codeText("ux-p1.intro-phase-interactive"))
                    : config.value(
                            "game.status.introduction",
                            MessageConfig.codeText("ux-p1.intro-phase-rules"));
        }
        var stage = instance.getGameStageEnum();
        return config.value(
                "game.status." + stage.name().toLowerCase(java.util.Locale.ROOT), stage.toString());
    }

    private String formatRoundLine(SidebarConfiguration config, BaseGameInstance instance) {
        int current = 0;
        int total = 0;
        if (instance.isFormalEventRun() && plugin.getScheduleManager() != null) {
            current = plugin.getScheduleManager().roundNumber(instance.getGameTypeEnum());
            total = plugin.getScheduleManager().totalRounds(instance.getGameTypeEnum());
        }
        return formatRoundLine(config, instance.getRunMode(), current, total);
    }

    private static String formatRoundLine(
            SidebarConfiguration config, GameRunMode runMode, int currentRound, int totalRounds) {
        if (runMode == GameRunMode.EVENT) {
            int current = Math.max(1, currentRound);
            int total = Math.max(current, totalRounds);
            return config.value(
                            "game.round-event",
                            MessageConfig.codeText("core-sidebar-manager.round-event"))
                    .replace("{round}", Integer.toString(current))
                    .replace("{total}", Integer.toString(total));
        }
        if (runMode == GameRunMode.DAILY) {
            return config.value(
                    "game.round-daily", MessageConfig.codeText("core-sidebar-manager.round-daily"));
        }
        return config.value(
                "game.round-manual", MessageConfig.codeText("core-sidebar-manager.round-manual"));
    }

    private List<String> renderLocalBingoRanking(
            SidebarConfiguration config,
            BingoArea bingo,
            SidebarConfiguration.GameTemplate template,
            ChampionshipTeam viewerTeam,
            int leaderLimit) {
        BingoRound round = bingo.getRound();
        if (round == null)
            return List.of(
                    config.value(
                            "ranking.none",
                            MessageConfig.codeText(
                                    "core-sidebar-manager.render-local-bingo-ranking-1")));
        List<ChampionshipTeam> ranked = round.rankedTeams();
        List<ChampionshipTeam> selected = selectRankingRows(ranked, viewerTeam, leaderLimit);
        List<String> result = new ArrayList<>();
        for (ChampionshipTeam team : selected) {
            int position = ranked.indexOf(team) + 1;
            String raw =
                    bingo.getRunMode() == GameRunMode.DAILY
                            ? team.equals(viewerTeam)
                                    ? config.value(
                                            "ranking.bingo-daily-own-row",
                                            MessageConfig.codeText(
                                                    "core-sidebar-manager.render-local-bingo-ranking-3"))
                                    : config.value(
                                            "ranking.bingo-daily-row",
                                            MessageConfig.codeText(
                                                    "core-sidebar-manager.render-local-bingo-ranking-2"))
                            : team.equals(viewerTeam)
                                    ? template.ownRankingLine()
                                    : template.rankingLine();
            String line =
                    raw.replace("{rank.team-color}", team.getColorCode())
                            .replace("{rank.position}", Integer.toString(position))
                            .replace("{rank.team}", team.getName())
                            .replace("{rank.score}", Integer.toString(round.score(team)))
                            .replace("{rank.tasks}", Integer.toString(round.completedCount(team)));
            result.add(line);
        }
        return result;
    }

    private List<String> renderLocalLaserShowdownRanking(
            SidebarConfiguration config,
            LaserShowdownTeamArea lasershowdown,
            SidebarConfiguration.GameTemplate template,
            ChampionshipTeam viewerTeam,
            int leaderLimit) {
        List<ChampionshipTeam> ranked = lasershowdown.getRankedTeams();
        if (ranked.isEmpty())
            return List.of(
                    config.value(
                            "ranking.none",
                            MessageConfig.codeText(
                                    "core-sidebar-manager.render-local-bingo-ranking-1")));
        List<String> result = new ArrayList<>();
        for (ChampionshipTeam team : selectRankingRows(ranked, viewerTeam, leaderLimit)) {
            int position = ranked.indexOf(team) + 1;
            String raw =
                    team.equals(viewerTeam) ? template.ownRankingLine() : template.rankingLine();
            result.add(
                    raw.replace("{rank.team-color}", team.getColorCode())
                            .replace("{rank.position}", Integer.toString(position))
                            .replace("{rank.team}", team.getName())
                            .replace(
                                    "{rank.score}",
                                    Integer.toString(lasershowdown.getTeamScore(team))));
        }
        return result;
    }

    private List<String> renderLocalConquestRanking(
            SidebarConfiguration config,
            ConquestArea conquest,
            SidebarConfiguration.GameTemplate template,
            ChampionshipTeam viewerTeam,
            int leaderLimit) {
        List<ChampionshipTeam> ranked = conquest.rankedTeams();
        if (ranked.isEmpty())
            return List.of(
                    config.value(
                            "ranking.none",
                            MessageConfig.codeText(
                                    "core-sidebar-manager.render-local-bingo-ranking-1")));
        List<String> result = new ArrayList<>();
        for (ChampionshipTeam team : selectRankingRows(ranked, viewerTeam, leaderLimit)) {
            int position = ranked.indexOf(team) + 1;
            String raw =
                    team.equals(viewerTeam) ? template.ownRankingLine() : template.rankingLine();
            result.add(
                    raw.replace("{rank.team-color}", team.getColorCode())
                            .replace("{rank.position}", Integer.toString(position))
                            .replace("{rank.team}", team.getName())
                            .replace("{rank.score}", Integer.toString(conquest.scoreOf(team))));
        }
        return result;
    }

    static <T> List<T> selectRankingRows(List<T> ranked, T viewerEntry) {
        return RankingWindow.select(ranked, viewerEntry, 8);
    }

    static <T> List<T> selectRankingRows(List<T> ranked, T viewerEntry, int maxRows) {
        return RankingWindow.selectBounded(ranked, viewerEntry, maxRows);
    }

    private RenderedSidebar renderEdit(
            Player player, PrepareSession session, SidebarConfiguration config) {
        List<String> errors = session.getFlow().validateForDisplay(session);
        BaseGameConfig map = session.getTarget().config();
        boolean correctWorld = session.getFlow().isInCorrectWorld(player, session.getTarget());
        boolean complete = errors.isEmpty();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("edit.game", session.getGameType().toString());
        values.put("edit.map", session.getAreaName());
        values.put(
                "edit.world",
                session.getTarget().worldName().isBlank()
                        ? config.value(
                                "map-edit.world-unbound",
                                MessageConfig.codeText("core-sidebar-manager.render-edit-1"))
                        : session.getTarget().worldName());
        values.put(
                "edit.world-status",
                correctWorld
                        ? config.value(
                                "map-edit.world-correct",
                                MessageConfig.codeText("core-sidebar-manager.render-edit-3"))
                        : config.value(
                                "map-edit.world-wrong",
                                MessageConfig.codeText("core-sidebar-manager.render-edit-2")));
        values.put("edit.done", Integer.toString(session.configDone()));
        values.put("edit.total", Integer.toString(session.configTotal()));
        values.put("edit.errors", Integer.toString(errors.size()));
        values.put("edit.progress-color", config.mapPresentation().progressColor(complete));
        values.put("edit.error-color", config.mapPresentation().errorColor(complete));
        values.put(
                "edit.revision",
                Integer.toString(Objects.requireNonNullElse(map.getPrepareRevision(), 0)));
        values.put("edit.publish-status", publishStatus(config, map));
        values.put("edit.warning", editWarning(config, map, complete, correctWorld));
        return renderTemplate(player, config.mapEdit(), values);
    }

    private RenderedSidebar renderMapStatus(
            Player player, List<MapDescriptor> maps, SidebarConfiguration config) {
        MapDescriptor primary = maps.getFirst();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("world.name", player.getWorld().getName());
        values.put("map.count", Integer.toString(maps.size()));
        values.put(
                "map.publish-status",
                maps.stream().allMatch(entry -> entry.config().isPrepareReady())
                        ? config.value(
                                "map-publish.all-ready",
                                MessageConfig.codeText("core-sidebar-manager.render-map-status-2"))
                        : config.value(
                                "map-publish.any-unpublished",
                                MessageConfig.codeText(
                                        "core-sidebar-manager.render-map-status-1")));
        values.put(
                "map.runtime-status",
                maps.stream()
                        .map(entry -> formatGameStatus(config, entry.instance()))
                        .distinct()
                        .reduce(
                                (left, right) ->
                                        left + config.mapPresentation().runtimeSeparator() + right)
                        .orElse(
                                config.value(
                                        "map-status.runtime-unknown",
                                        MessageConfig.codeText(
                                                "core-sidebar-manager.render-map-status-3"))));
        values.put(
                "map.revision",
                Integer.toString(
                        Objects.requireNonNullElse(primary.config().getPrepareRevision(), 0)));

        int maxMapEntries = Math.max(1, Math.min(4, 16 - config.mapStatus().lines().size()));
        List<Component> lines = new ArrayList<>();
        for (String raw : config.mapStatus().lines()) {
            if ("{map.entries}".equals(raw)) {
                for (MapDescriptor descriptor : maps.stream().limit(maxMapEntries).toList()) {
                    lines.add(
                            LegacyText.component(
                                    config.mapPresentation()
                                            .mapEntry(
                                                    descriptor.game(),
                                                    descriptor.mapName(),
                                                    descriptor.config().isPrepareReady(),
                                                    descriptor.config().isPreparePublished())));
                }
                continue;
            }
            lines.add(resolve(player, raw, values, false));
        }
        return normalize(resolve(player, config.mapStatus().title(), values, false), lines);
    }

    private List<MapDescriptor> mapsIn(World world) {
        if (!refreshingBatch) return buildWorldIndex().getOrDefault(world.getName(), List.of());
        if (batchWorldIndex == null) batchWorldIndex = buildWorldIndex();
        return batchWorldIndex.getOrDefault(world.getName(), List.of());
    }

    private Map<String, List<MapDescriptor>> buildWorldIndex() {
        Map<String, Map<String, MapDescriptor>> worlds = new LinkedHashMap<>();
        for (GameTypeEnum gameType : GameTypeEnum.values()) {
            if (!plugin.getGameManager().isGameManagerLoaded(gameType)) continue;
            BaseGameInstanceManager<? extends BaseGameInstance> manager =
                    plugin.getGameManager().getAreaManager(gameType);
            if (manager == null) continue;
            for (BaseGameInstance instance : manager.getRuntimeInstances()) {
                String mapName =
                        Objects.toString(
                                instance.getGameConfig().getConfigName(),
                                instance.getGameConfig().getAreaName());
                worlds.computeIfAbsent(instance.getWorldName(), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(
                                gameType.name()
                                        + '\u0000'
                                        + mapName.toLowerCase(java.util.Locale.ROOT),
                                new MapDescriptor(
                                        gameType, mapName, instance.getGameConfig(), instance));
            }
        }
        Map<String, List<MapDescriptor>> index = new LinkedHashMap<>();
        worlds.forEach(
                (name, maps) ->
                        index.put(
                                name,
                                maps.values().stream()
                                        .sorted(
                                                Comparator.comparing(
                                                                (MapDescriptor value) ->
                                                                        value.game().ordinal())
                                                        .thenComparing(
                                                                MapDescriptor::mapName,
                                                                String.CASE_INSENSITIVE_ORDER))
                                        .toList()));
        return index;
    }

    private RenderedSidebar renderTemplate(
            Player player, SidebarConfiguration.Template template, Map<String, String> values) {
        SidebarConfiguration config = configuration;
        boolean papi = config != null && config.papiFallback();
        return renderRaw(player, template.title(), template.lines(), values, papi);
    }

    /** Runs the PAPI compatibility pass once per viewer/snapshot rather than once per line. */
    private RenderedSidebar renderRaw(
            Player player,
            String title,
            List<String> rawLines,
            Map<String, String> values,
            boolean papi) {
        Map<String, String> effectiveValues = withViewerValues(player, values);
        StringBuilder batch = new StringBuilder(replaceValues(title, effectiveValues));
        for (String line : rawLines)
            batch.append('\u0000').append(replaceValues(line, effectiveValues));
        String renderedBatch = batch.toString();
        if (papi && renderedBatch.indexOf('%') >= 0) {
            renderedBatch = PlaceholderAPI.setPlaceholders(player, renderedBatch);
        }
        String[] parts = renderedBatch.split(Character.toString(0), -1);
        Component renderedTitle = LegacyText.component(parts[0]);
        List<Component> lines = new ArrayList<>(rawLines.size());
        for (int index = 1; index < parts.length; index++)
            lines.add(LegacyText.component(parts[index]));
        return normalize(renderedTitle, lines);
    }

    private static String replaceValues(String raw, Map<String, String> values) {
        String value = raw;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            value =
                    value.replace(
                            "{" + entry.getKey() + "}", Objects.toString(entry.getValue(), ""));
        }
        return value;
    }

    private Component resolve(Player player, String raw, Map<String, String> values, boolean papi) {
        String value = replaceValues(raw, withViewerValues(player, values));
        if (papi && value.indexOf('%') >= 0) value = PlaceholderAPI.setPlaceholders(player, value);
        return LegacyText.component(value);
    }

    private Map<String, String> withViewerValues(Player player, Map<String, String> values) {
        ChampionshipTeam viewerTeam = plugin.getTeamManager().getTeamByPlayer(player);
        SidebarConfiguration config = configuration;
        String spectatorLabel =
                config != null
                        ? config.value(
                                "game.spectator",
                                MessageConfig.codeText("core-sidebar-manager.render-game-3"))
                        : MessageConfig.codeText("core-sidebar-manager.render-game-3");
        Map<String, String> effective = new LinkedHashMap<>();
        effective.put(
                "viewer.team", viewerTeam == null ? spectatorLabel : viewerTeam.getColoredName());
        effective.putAll(values);
        return effective;
    }

    private static RenderedSidebar normalize(Component title, List<Component> requested) {
        if (requested.size() <= SidebarConfiguration.MAX_LINES)
            return new RenderedSidebar(title, List.copyOf(requested));
        return new RenderedSidebar(
                title, List.copyOf(requested.subList(0, SidebarConfiguration.MAX_LINES)));
    }

    private void hide(Player player) {
        rendered.remove(player.getUniqueId());
        if (sidebar != null) sidebar.hide(player);
    }

    private static String publishStatus(SidebarConfiguration sidebar, BaseGameConfig config) {
        if (config.isPrepareReady())
            return sidebar.value(
                    "map-publish.ready",
                    MessageConfig.codeText("core-sidebar-manager.publish-status-1"));
        if (config.isPreparePublished())
            return sidebar.value(
                    "map-publish.published",
                    MessageConfig.codeText("core-sidebar-manager.publish-status-2"));
        return sidebar.value(
                "map-publish.unpublished",
                MessageConfig.codeText("core-sidebar-manager.publish-status-3"));
    }

    private static String editWarning(
            SidebarConfiguration sidebar,
            BaseGameConfig config,
            boolean complete,
            boolean correctWorld) {
        if (!correctWorld)
            return sidebar.value(
                    "map-edit.world-invalid",
                    MessageConfig.codeText("core-sidebar-manager.edit-warning-1"));
        if (!complete)
            return sidebar.value(
                    "map-edit.incomplete",
                    MessageConfig.codeText("core-sidebar-manager.edit-warning-2"));
        if (config.isPrepareDirty())
            return sidebar.value(
                    "map-edit.dirty",
                    MessageConfig.codeText("core-sidebar-manager.edit-warning-3"));
        return sidebar.value(
                "map-edit.complete", MessageConfig.codeText("core-sidebar-manager.edit-warning-4"));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Bukkit.getScheduler()
                .runTaskLater(
                        plugin,
                        () -> {
                            if (event.getPlayer().isOnline()) invalidate(event.getPlayer());
                        },
                        2L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        hide(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        invalidate(event.getPlayer());
    }

    private record RenderedSidebar(Component title, List<Component> lines) {}

    private record MapDescriptor(
            GameTypeEnum game, String mapName, BaseGameConfig config, BaseGameInstance instance) {}
}

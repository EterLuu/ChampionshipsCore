package ink.ziip.championshipscore.core.presentation.sidebar;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.lobby.DailyPlayerSnapshot;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresence;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.spectate.SpectatorFocus;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.presentation.text.SidelineLabels;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorRole;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.SharedSidebar;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.RankingWindow;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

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
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private boolean fullInvalidation;
    private final Set<UUID> dirtyPlayers = new HashSet<>();
    private Map<String, List<MapDescriptor>> batchWorldIndex;
    private boolean refreshingBatch;
    private final Map<String, Component> batchTemplates = new HashMap<>();
    private final Map<String, Component> batchValues = new HashMap<>();
    private final Map<ArenaSlot<?>, Map<UUID, Double>> batchScores = new IdentityHashMap<>();

    public CoreSidebarManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        File file = plugin.paths().scoreboardsFile().toFile();
        BaseConfigurationFile.seedResource(plugin, "scoreboards.yml", file.toPath());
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
                                                        MessageConfig.logText(
                                                                "logs.server.sidebar.packet-tag"),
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
        File file = plugin.paths().scoreboardsFile().toFile();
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
                                    MessageConfig.logText("logs.server.sidebar.config-tag"),
                                    MessageConfig.logText("logs.server.sidebar.loaded")));
            return true;
        } catch (RuntimeException exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "Sidebar",
                                    MessageConfig.logText("logs.server.sidebar.config-tag"),
                                    MessageConfig.logText(
                                            "logs.server.sidebar.invalid-config",
                                            exception.getMessage())),
                            exception);
            return false;
        }
    }

    public Map<String, String> worldWorkerPresentation(
            GameTypeEnum game, GameRunMode runMode, int currentRound, int totalRounds) {
        SidebarConfiguration config = configuration;
        if (config == null) return Map.of();
        LinkedHashMap<String, String> fields = new LinkedHashMap<>(config.worldWorkerFields(game));
        fields.put(
                "sidebar.round-line", formatRoundLine(config, runMode, currentRound, totalRounds));
        fields.put("sidebar.viewer-status", SidelineLabels.sidebarStatus(spectatorRole(config)));
        if (game == GameTypeEnum.Bingo && runMode == GameRunMode.DAILY) {
            fields.put(
                    "sidebar.ranking-line",
                    config.value(
                            "ranking.bingo-daily-row",
                            MessageConfig.sidebarTemplate("presentation.sidebar.bingo-row")));
            fields.put(
                    "sidebar.own-ranking-line",
                    config.value(
                            "ranking.bingo-daily-own-row",
                            MessageConfig.sidebarTemplate("presentation.sidebar.bingo-own-row")));
        }
        return Map.copyOf(fields);
    }

    /** Explicit invalidation hook used by game and prepare lifecycle transitions. */
    public void invalidate(@NotNull Player player) {
        dirtyPlayers.remove(player.getUniqueId());
        rendered.remove(player.getUniqueId());
        if (player.isOnline()) refresh(player);
    }

    /** Score changes share the next server tick with any pending full invalidation. */
    public void invalidateScore(@NotNull UUID playerId) {
        if (fullInvalidation || !scheduleInvalidation()) return;
        dirtyPlayers.add(playerId);
    }

    public void invalidateAll() {
        if (scheduleInvalidation()) fullInvalidation = true;
    }

    private boolean scheduleInvalidation() {
        if (invalidationTask != null) return true;
        if (sidebar == null || !plugin.isEnabled() || plugin.getServer() == null) return false;
        SharedSidebar owner = sidebar;
        invalidationTask =
                plugin.getServer().getScheduler().runTask(plugin, () -> flushInvalidation(owner));
        return true;
    }

    private void flushInvalidation(SharedSidebar owner) {
        if (sidebar != owner || invalidationTask == null) return;
        invalidationTask = null;
        if (!plugin.isEnabled()) {
            cancelInvalidation();
            return;
        }
        if (fullInvalidation) {
            refreshAll();
            return;
        }
        // Detach this batch before rendering so new awards can queue the following tick.
        var players = List.copyOf(dirtyPlayers);
        dirtyPlayers.clear();
        refreshBatch(
                () -> {
                    for (UUID id : players) {
                        Player player = plugin.getServer().getPlayer(id);
                        if (player != null && player.isOnline()) refresh(player);
                    }
                });
    }

    private void cancelInvalidation() {
        if (invalidationTask != null) invalidationTask.cancel();
        invalidationTask = null;
        fullInvalidation = false;
        dirtyPlayers.clear();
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
        if (fullInvalidation) rendered.clear();
        cancelInvalidation();
        refreshBatch(() -> plugin.getServer().getOnlinePlayers().forEach(this::refresh));
    }

    private void refreshBatch(Runnable render) {
        refreshingBatch = true;
        batchWorldIndex = null;
        try {
            render.run();
        } finally {
            refreshingBatch = false;
            batchScores.clear();
            batchTemplates.clear();
            batchValues.clear();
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

    record GameView(ArenaSlot<?> instance, boolean spectator, SidelineReason sideline) {}

    GameView gameView(UUID id) {
        return gameView(plugin.getGameManager().presence().presenceOf(id));
    }

    private GameView gameView(ActorPresence actor) {
        return new GameView(
                actor.spectating() ? actor.spectatorArea() : actor.activeMatch(),
                actor.spectating(),
                actor.sideline());
    }

    RenderedSidebar render(Player player, SidebarConfiguration config) {
        var actor = plugin.getGameManager().presence().presenceOf(player.getUniqueId());
        var view = gameView(actor);
        if (view.instance() != null)
            return renderGame(
                    player,
                    view.spectator()
                            ? new GameView(
                                    plugin.getGameManager()
                                            .getSpectatorManager()
                                            .focusArea(player, view.instance()),
                                    true,
                                    view.sideline())
                            : view,
                    config);

        EditorSession<SetupTarget> session = actor.editor();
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
                            ? MessageConfig.codeText("daily.lobby.idle-hint")
                            : daily.selectedGame());
            values.put("daily.queue-state", daily.queueState());
            values.put("daily.queue-players", Integer.toString(daily.queuePlayers()));
            values.put(
                    "daily.countdown",
                    daily.countdown() < 0
                            ? "-"
                            : ink.ziip.championshipscore.core.presentation.text.CoreMessages
                                    .bossBarTime(daily.countdown()));
            return renderTemplate(player, config.dailyLobby(), values);
        }

        var vote = plugin.getVoteManager();
        if (vote != null && vote.isVotingOrRevealing()) return renderVoting(player, config, vote);

        List<MapDescriptor> maps = mapsIn(player.getWorld());
        if (player.hasPermission(ChampionshipPermissions.ADMIN) && !maps.isEmpty()) {
            return renderMapStatus(player, maps, config);
        }
        return renderTemplate(player, config.lobby(), lobbyValues(player.getUniqueId()));
    }

    private RenderedSidebar renderVoting(
            Player player, SidebarConfiguration config, VoteManager vote) {
        var ranks = plugin.getRankManager();
        int round = ranks.getRound() + 1;
        var values = new LinkedHashMap<String, String>();
        values.put("vote.round", Integer.toString(round));
        values.put("vote.round-max", Integer.toString(ranks.getTotalEventRounds()));
        values.put("vote.weight", Double.toString(ranks.getPointMultiple(round)));
        values.put(
                "vote.time",
                vote.isRevealing()
                        ? MessageConfig.legacyText("event.vote.rolling")
                        : CoreMessages.bossBarTime(vote.getRemainingSeconds())
                                + (vote.isBlindPhase()
                                        ? MessageConfig.legacyText("event.vote.blind")
                                        : ""));
        values.put("vote.turnout", vote.getTotalVoteCount() + "/" + vote.getEligibleVoterCount());
        var choice = vote.getPlayerVote(player);
        boolean preview =
                player.hasPermission(ChampionshipPermissions.ADMIN)
                        || plugin.getTeamManager().getTeamByPlayer(player) == null;
        values.put(
                "vote.my-choice",
                preview
                        ? MessageConfig.legacyText("event.vote.preview")
                        : choice == null
                                ? MessageConfig.legacyText("event.vote.prompt")
                                : choice.toString());

        var template = config.voting();
        var lines = new ArrayList<String>();
        for (String line : template.lines()) {
            if (!line.equals("{vote.top-entries}")) {
                lines.add(line);
                continue;
            }
            var candidates = vote.topCandidates();
            if (candidates.isEmpty()) lines.add(MessageConfig.codeText("event.vote.empty"));
            int rank = 0;
            for (var candidate : candidates) {
                String prefix = "vote.entry-" + (++rank) + ".";
                values.put(prefix + "rank", Integer.toString(rank));
                values.put(prefix + "game", candidate.game().toString());
                values.put(prefix + "count", vote.displayedVotes(candidate.votes()));
                lines.add(config.votingEntry().replace("{vote.", "{" + prefix));
            }
        }
        return renderRaw(player, template.title(), lines, values, config.papiFallback());
    }

    Map<String, String> lobbyValues(UUID id) {
        var ranks = plugin.getRankManager();
        int round = ranks.getRound();
        return Map.of(
                "lobby.round-total", String.valueOf(round),
                "lobby.round-max", String.valueOf(ranks.getTotalEventRounds()),
                "lobby.round-weight", String.valueOf(ranks.getPointMultiple(round + 1)),
                "lobby.player-points", LegacyText.formatPoints(ranks.getPlayerPoints(id)),
                "lobby.player-rank", rankText(ranks.getPlayerRank(id)),
                "lobby.team-points", LegacyText.formatPoints(ranks.getPlayerTeamPoints(id)),
                "lobby.team-rank", rankText(ranks.getPlayerTeamRank(id)));
    }

    private static String rankText(int rank) {
        return rank <= 0 || rank == Integer.MAX_VALUE ? "-" : Integer.toString(rank);
    }

    private static Map<UUID, Double> displayScores(ArenaSlot<?> instance) {
        var session = instance.activeSession();
        return session == null
                ? instance.getPlayerPointsSnapshot()
                : session.provisionalScores().orElseGet(instance::getPlayerPointsSnapshot);
    }

    private static String spectatorRole(SidebarConfiguration config) {
        return config.value(
                "game.role-spectator", MessageConfig.codeText("presentation.sidebar.spectator"));
    }

    RenderedSidebar renderGame(Player player, GameView view, SidebarConfiguration config) {
        ArenaSlot<?> instance = view.instance();
        boolean spectator = view.spectator();
        // A held spectator can still reference the previous slot between formal rounds.
        // Only a live session can supply the game-specific sidebar values.
        if (instance.activeSession() == null)
            return renderTemplate(player, config.lobby(), lobbyValues(player.getUniqueId()));
        SidebarConfiguration.GameTemplate game = config.game(instance.getGameTypeEnum());
        SidebarConfiguration.Template template =
                game.templateFor(instance.getGameConfig().getConfigName());
        Map<String, String> values = new LinkedHashMap<>();
        values.put("game.name", instance.getGameTypeEnum().toString());
        if (instance.getGameTypeEnum() == GameTypeEnum.MineHunt) {
            for (String key : List.of("hunt.elapsed", "hunt.runners", "hunt.hunters", "hunt.phase"))
                values.put(key, "-");
        }
        values.put("game.map", Objects.toString(instance.getGameConfig().getConfigName(), "-"));
        values.put("game.world", Objects.toString(instance.getWorldName(), "-"));
        values.put("game.status", formatGameStatus(config, instance));
        String viewerRole =
                view.sideline() != null
                        ? SidelineLabels.of(view.sideline())
                        : spectator
                                ? spectatorRole(config)
                                : config.value(
                                        "game.role-participant",
                                        MessageConfig.codeText("presentation.sidebar.participant"));
        values.put("viewer.status", spectator ? SidelineLabels.sidebarStatus(viewerRole) : "");
        values.put("game.round-line", formatRoundLine(config, instance));
        values.put("game.run-mode", instance.getRunMode().name());
        values.put("game.instance", Integer.toString(instance.getCopyIndex() + 1));
        values.put("viewer.role", viewerRole);
        SpectatorFocus focus = SpectatorFocus.OVERVIEW;
        if (spectator) {
            var manager = plugin.getGameManager().getSpectatorManager();
            focus = manager.focus(player, instance);
            manager.showFocus(player, focus);
        }
        ChampionshipTeam viewerTeam =
                spectator ? focus.team() : plugin.getTeamManager().getTeamByPlayer(player);
        var scores =
                refreshingBatch
                        ? batchScores.computeIfAbsent(instance, CoreSidebarManager::displayScores)
                        : displayScores(instance);
        var subject = focus.player() == null ? player.getUniqueId() : focus.player();
        values.put("score.personal", LegacyText.formatPoints(scores.getOrDefault(subject, 0d)));
        java.util.function.ToDoubleFunction<ChampionshipTeam> total =
                team ->
                        team.getMembers().stream()
                                .mapToDouble(id -> scores.getOrDefault(id, 0d))
                                .sum();
        values.put(
                "score.team",
                LegacyText.formatPoints(viewerTeam == null ? 0 : total.applyAsDouble(viewerTeam)));
        String scoreLine = config.rawValue("game.score-line", "{score.personal} • {score.team}");
        if (spectator) {
            values.put(
                    "spectator.focus",
                    focus.player() == null ? "" : plugin.getPlayerManager().getPlayerName(subject));
            values.put(
                    "spectator.area",
                    focus.arena() < 0
                            ? ""
                            : MessageConfig.codeText("spectator.focus-area")
                                            .replace("%area%", String.valueOf(focus.arena() + 1))
                                    + " · ");
            scoreLine =
                    viewerTeam == null
                            ? config.rawValue("game.overview", "")
                            : config.rawValue("game.focus-line", "{viewer.team} {score.team}");
            if (focus.player() != null)
                scoreLine =
                        config.rawValue(
                                "game.follow-line", "{spectator.focus} {viewer.team} {score.team}");
        }
        var board = template.lines(spectator);
        values.put(
                "viewer.team",
                viewerTeam == null
                        ? config.value(
                                "game.spectator",
                                MessageConfig.codeText("presentation.sidebar.spectator-label"))
                        : viewerTeam.getColoredName());
        boolean blankRoundLine = values.getOrDefault("game.round-line", "").isBlank();
        int effectiveTemplateLines =
                board.size() - (blankRoundLine && board.contains("{game.round-line}") ? 1 : 0);
        var contribution =
                new SidebarContribution(
                        config,
                        game,
                        values,
                        player,
                        viewerTeam,
                        spectator,
                        board,
                        effectiveTemplateLines);
        contribution.focus(focus);
        if (contribution.hasSlot("{spectator.leaders}")) {
            var ranked =
                    instance.getGameTeams().stream()
                            .sorted(Comparator.comparingDouble(total).reversed())
                            .toList();
            contribution.leaders(
                    ranked, team -> LegacyText.formatPoints(total.applyAsDouble(team)));
        }
        instance.contributeSidebar(contribution);
        List<String> lines = new ArrayList<>();
        for (String raw : board) {
            if ("{game.round-line}".equals(raw) && blankRoundLine) continue;
            for (var line : contribution.expand(raw))
                lines.add(line.replace("{game.score-line}", scoreLine));
        }
        var rendered = renderRaw(player, template.title(), lines, values, config.papiFallback());
        if (!spectator) return rendered;
        var role =
                view.sideline() == null
                        ? SpectatorRole.GUEST
                        : SpectatorRole.valueOf(view.sideline().name());
        var own = view.sideline() == null ? null : plugin.getTeamManager().getTeamByPlayer(player);
        var label =
                own == null
                        ? null
                        : Component.text(own.getName(), TeamColors.parse(own.getColorCode()));
        return new RenderedSidebar(
                rendered.title(), GuiConfig.spectatorView().sidebar(rendered.lines(), role, label));
    }

    static List<String> holderRows(
            List<UUID> holders, UUID viewer, int templateSize, Function<UUID, String> displayName) {
        if (holders.isEmpty())
            return List.of(MessageConfig.legacyText("games.HotyCodyDusky.items.holders-none"));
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
            rows.add(
                    MessageConfig.legacyText(
                            "games.HotyCodyDusky.items.more-holders", holders.size() - visible));
        return rows;
    }

    private static String formatGameStatus(SidebarConfiguration config, ArenaSlot<?> instance) {
        if (instance.isIntroductionPhase()) {
            return instance.isInteractiveIntroductionPhase()
                    ? config.value(
                            "game.status.interactive-intro",
                            MessageConfig.codeText("games.common.intro-phase-interactive"))
                    : config.value(
                            "game.status.introduction",
                            MessageConfig.codeText("games.common.intro-phase-rules"));
        }
        var stage = instance.getGameStageEnum();
        return config.value(
                "game.status." + stage.name().toLowerCase(java.util.Locale.ROOT), stage.toString());
    }

    private String formatRoundLine(SidebarConfiguration config, ArenaSlot<?> instance) {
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
                            MessageConfig.sidebarTemplate("presentation.sidebar.round-event"))
                    .replace("{round}", Integer.toString(current))
                    .replace("{total}", Integer.toString(total));
        }
        if (runMode == GameRunMode.DAILY) {
            return config.value(
                    "game.round-daily", MessageConfig.codeText("presentation.sidebar.round-daily"));
        }
        return config.value(
                "game.round-manual", MessageConfig.codeText("presentation.sidebar.round-manual"));
    }

    static <T> List<T> selectRankingRows(List<T> ranked, T viewerEntry) {
        return RankingWindow.select(ranked, viewerEntry, 8);
    }

    static <T> List<T> selectRankingRows(List<T> ranked, T viewerEntry, int maxRows) {
        return RankingWindow.selectBounded(ranked, viewerEntry, maxRows);
    }

    private RenderedSidebar renderEdit(
            Player player, EditorSession<SetupTarget> session, SidebarConfiguration config) {
        List<String> errors = session.validationErrors();
        BaseGameConfig map = session.getTarget().config();
        boolean correctWorld = session.correctWorld(player);
        boolean complete = errors.isEmpty();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("edit.game", session.getGameType().toString());
        values.put("edit.map", session.getAreaName());
        values.put(
                "edit.world",
                session.getTarget().worldName().isBlank()
                        ? config.value(
                                "map-edit.world-unbound",
                                MessageConfig.codeText("presentation.sidebar.edit-lobby"))
                        : session.getTarget().worldName());
        values.put(
                "edit.world-status",
                correctWorld
                        ? config.value(
                                "map-edit.world-correct",
                                MessageConfig.codeText("presentation.sidebar.edit-valid"))
                        : config.value(
                                "map-edit.world-wrong",
                                MessageConfig.codeText("presentation.sidebar.edit-invalid")));
        values.put("edit.done", Integer.toString(session.configDone()));
        values.put("edit.total", Integer.toString(session.configTotal()));
        values.put("edit.errors", Integer.toString(errors.size()));

        values.put(
                "edit.revision",
                Integer.toString(Objects.requireNonNullElse(map.getPrepareRevision(), 0)));
        values.put("edit.publish-status", publishStatus(config, map));
        values.put("edit.warning", editWarning(config, map, complete, correctWorld));
        var template = config.mapEdit();
        var lines =
                template.lines().stream()
                        .map(
                                line ->
                                        line.replace(
                                                        "{edit.progress-color}",
                                                        config.mapPresentation()
                                                                .progressColor(complete))
                                                .replace(
                                                        "{edit.error-color}",
                                                        config.mapPresentation()
                                                                .errorColor(complete)))
                        .toList();
        return renderRaw(player, template.title(), lines, values, config.papiFallback());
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
                                MessageConfig.codeText("presentation.sidebar.map-published"))
                        : config.value(
                                "map-publish.any-unpublished",
                                MessageConfig.codeText("presentation.sidebar.map-dirty")));
        values.put(
                "map.runtime-status",
                maps.stream()
                        .map(entry -> formatGameStatus(config, entry.instance()))
                        .distinct()
                        .reduce(
                                (left, right) ->
                                        left
                                                + LegacyText.translateColorCodes(
                                                        config.mapPresentation().runtimeSeparator())
                                                + right)
                        .orElse(
                                config.value(
                                        "map-status.runtime-unknown",
                                        MessageConfig.codeText(
                                                "presentation.sidebar.map-unknown"))));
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
                            ComponentTemplates.render(
                                    config.mapPresentation()
                                            .mapEntry(
                                                    descriptor.game(),
                                                    "{map.name}",
                                                    descriptor.config().isPrepareReady(),
                                                    descriptor.config().isPreparePublished()),
                                    Map.of("{map.name}", Component.text(descriptor.mapName()))));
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
            ArenaSlotManager<?, ?> manager = plugin.getGameManager().getAreaManager(gameType);
            if (manager == null) continue;
            for (ArenaSlot<?> instance : manager.getRuntimeInstances()) {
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
        var args = sidebarArguments(withViewerValues(player, values));
        var renderedTitle = renderLine(title, args);
        var lines = rawLines.stream().map(line -> renderLine(line, args)).toList();
        if (!papi
                || (title.indexOf('%') < 0
                        && rawLines.stream().noneMatch(line -> line.indexOf('%') >= 0))) {
            return normalize(renderedTitle, lines);
        }
        // PAPI is a legacy String boundary. Never reparse expansion output as MiniMessage.
        var batch = new StringBuilder(LegacyText.serialize(renderedTitle));
        for (var line : lines) batch.append('\u0000').append(LegacyText.serialize(line));
        String[] parts =
                PlaceholderAPI.setPlaceholders(player, batch.toString())
                        .split(Character.toString(0), -1);
        return normalize(
                LegacyText.legacyComponent(parts[0]),
                java.util.Arrays.stream(parts).skip(1).map(LegacyText::legacyComponent).toList());
    }

    private Component renderLine(String raw, Map<String, Component> args) {
        if (!refreshingBatch) return ComponentTemplates.render(raw, args);
        return ComponentTemplates.render(
                batchTemplates.computeIfAbsent(raw, LegacyText::component), args);
    }

    private Map<String, Component> sidebarArguments(Map<String, String> values) {
        var result = new LinkedHashMap<String, Component>();
        values.forEach(
                (key, value) ->
                        result.put(
                                "{" + key + "}",
                                refreshingBatch
                                        ? batchValues.computeIfAbsent(
                                                value, LegacyText::legacyComponent)
                                        : LegacyText.legacyComponent(value)));
        return result;
    }

    private Component resolve(Player player, String raw, Map<String, String> values, boolean papi) {
        return renderRaw(player, raw, List.of(), values, papi).title();
    }

    private Map<String, String> withViewerValues(Player player, Map<String, String> values) {
        ChampionshipTeam viewerTeam = plugin.getTeamManager().getTeamByPlayer(player);
        SidebarConfiguration config = configuration;
        String spectatorLabel =
                config != null
                        ? config.value(
                                "game.spectator",
                                MessageConfig.codeText("presentation.sidebar.spectator-label"))
                        : MessageConfig.codeText("presentation.sidebar.spectator-label");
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
        dirtyPlayers.remove(player.getUniqueId());
        rendered.remove(player.getUniqueId());
        if (sidebar != null) sidebar.hide(player);
    }

    private static String publishStatus(SidebarConfiguration sidebar, BaseGameConfig config) {
        if (config.isPrepareReady())
            return sidebar.value(
                    "map-publish.ready", MessageConfig.codeText("presentation.sidebar.published"));
        if (config.isPreparePublished())
            return sidebar.value(
                    "map-publish.published",
                    MessageConfig.codeText("presentation.sidebar.unpublished-changes"));
        return sidebar.value(
                "map-publish.unpublished",
                MessageConfig.codeText("presentation.sidebar.unpublished"));
    }

    private static String editWarning(
            SidebarConfiguration sidebar,
            BaseGameConfig config,
            boolean complete,
            boolean correctWorld) {
        if (!correctWorld)
            return sidebar.value(
                    "map-edit.world-invalid",
                    MessageConfig.codeText("presentation.sidebar.wrong-world"));
        if (!complete)
            return sidebar.value(
                    "map-edit.incomplete",
                    MessageConfig.codeText("presentation.sidebar.incomplete"));
        if (config.isPrepareDirty())
            return sidebar.value(
                    "map-edit.dirty",
                    MessageConfig.codeText("presentation.sidebar.publish-required"));
        return sidebar.value(
                "map-edit.complete", MessageConfig.codeText("presentation.sidebar.complete"));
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

    record RenderedSidebar(Component title, List<Component> lines) {}

    private record MapDescriptor(
            GameTypeEnum game, String mapName, BaseGameConfig config, ArenaSlot<?> instance) {}
}

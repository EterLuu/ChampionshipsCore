package ink.ziip.championshipscore.core.game.slot;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.framework.*;
import ink.ziip.championshipscore.core.game.instance.*;
import ink.ziip.championshipscore.core.game.session.*;
import ink.ziip.championshipscore.core.game.start.*;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;

/**
 * A permanent (game, map, copy) identity. Only the slot crosses service boundaries. Factories run
 * after template projection and before the world and chunk readiness barrier.
 */
public class ArenaSlot<C extends BaseGameConfig> extends SlotLifecycle<C> {
    private final int copyIndex;
    private final @Nullable SessionFactory<C> factory;
    private final @Nullable Function<C, VenueLayout> layout;
    private volatile @Nullable MatchSession<C> activeSession;

    public ArenaSlot(
            RuntimePlugin plugin,
            GameTypeEnum game,
            C config,
            int copyIndex,
            Function<C, VenueLayout> layout,
            SessionFactory<C> factory) {
        super(plugin, game, config, true);
        if (copyIndex < 0) throw new IllegalArgumentException("Negative copy index");
        this.copyIndex = copyIndex;
        this.layout = Objects.requireNonNull(layout);
        this.factory = Objects.requireNonNull(factory);
    }

    public ArenaSlot(RuntimePlugin plugin, GameTypeEnum game, C config, SessionFactory<C> factory) {
        this(plugin, game, config, 0, SingleArenaVenue::from, factory);
    }

    /** Remote slots have no local world or session factory. Their driver supplies the venue. */
    protected ArenaSlot(RuntimePlugin plugin, GameTypeEnum type, C config) {
        super(plugin, type, config, false);
        copyIndex = 0;
        factory = null;
        layout = null;
    }

    @Override
    protected final ArenaSlot<C> slot() {
        return this;
    }

    public String getTeamPointsRank() {
        Map<ChampionshipTeam, Double> teamPoints = new ConcurrentHashMap<>();
        for (ChampionshipTeam championshipTeam : getGameTeams()) {
            teamPoints.put(championshipTeam, getTeamPoints(championshipTeam));
        }
        ArrayList<Map.Entry<ChampionshipTeam, Double>> list;
        list = new ArrayList<>(teamPoints.entrySet());
        list.sort(Map.Entry.comparingByValue());

        Collections.reverse(list);

        StringBuilder stringBuilder = new StringBuilder();

        stringBuilder
                .append(GameMessages.GAME_BOARD_BAR.replace("%game%", gameTypeEnum.toString()))
                .append("\n");

        int i = 1;
        for (Map.Entry<ChampionshipTeam, Double> entry : list) {
            if (i > 5) break;
            String row =
                    GameMessages.GAME_BOARD_RWO
                            .replace("%team_rank%", String.valueOf(i))
                            .replace("%team%", entry.getKey().getColoredName())
                            .replace("%team_point%", LegacyText.formatPoints(entry.getValue()));

            stringBuilder.append(row).append("\n");

            i++;
        }

        return stringBuilder.toString();
    }

    public final void log(java.util.logging.Level level, String action, String detail) {
        logGame(level, action, detail);
    }

    @Override
    protected Location resolveIntroductionSpawnPoint() {
        var spawn = activeSession == null ? null : activeSession.lessonSpawn();
        return spawn != null ? spawn : super.resolveIntroductionSpawnPoint();
    }

    @Override
    protected GameMode participantIntroductionMode() {
        return activeSession != null && activeSession.interactiveIntroduction()
                ? GameMode.ADVENTURE
                : super.participantIntroductionMode();
    }

    @Override
    public int getTimer() {
        return activeSession == null ? super.getTimer() : activeSession.remainingSeconds();
    }

    @Override
    public boolean isSpectatorLocationAllowed(Location at) {
        return activeSession == null
                ? super.isSpectatorLocationAllowed(at)
                : activeSession.allowsSpectator(at);
    }

    @Override
    protected void applySpectatorGameMode(Player player) {
        if (activeSession != null) activeSession.showSpectatorOverlay(player);
    }

    @Override
    protected void clearSpectatorGameMode(Player player) {
        if (activeSession != null) {
            activeSession.focus().forget(player.getUniqueId());
            activeSession.clearSpectatorOverlay(player);
        }
    }

    public final RuntimePlugin plugin() {
        return plugin;
    }

    @Override
    public C getGameConfig() {
        return gameConfig;
    }

    @Override
    public int getCopyIndex() {
        return copyIndex;
    }

    public final @Nullable MatchSession<C> activeSession() {
        return activeSession;
    }

    public boolean paired() {
        return GameStartRules.topology(getGameTypeEnum()) != GameStartRules.Topology.MULTI_TEAM;
    }

    /** Look up geometry against the current projection, never a previous match's world. */
    public VenueLayout venue() {
        if (layout == null) throw new IllegalStateException("Remote driver must supply its venue");
        return layout.apply(getGameConfig());
    }

    @Override
    public SubArenaPolicy subArenaPolicy() {
        return venue().subArenaPolicy();
    }

    @Override
    public int subArenaCount() {
        return venue().subArenaCount();
    }

    @Override
    public List<Integer> playableSubArenaIndices() {
        return venue().playableSubArenaIndices();
    }

    @Override
    public void validateSubArenas(List<Integer> selected, int teams) {
        venue().validateSubArenas(selected, teams);
    }

    public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
        return right != null && left != null && tryStartGame(List.of(right, left));
    }

    public boolean tryStartGame(List<ChampionshipTeam> teams) {
        if (teams == null || teams.stream().anyMatch(Objects::isNull)) return false;
        return tryStartGame(
                teams, teams.stream().flatMap(team -> team.getMembers().stream()).toList());
    }

    public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> participants) {
        if (factory == null
                || isDisposed()
                || activeSession != null
                || getGameStageEnum() != GameStageEnum.WAITING
                || !mayStart(getExecutionContext())
                || teams == null
                || participants == null
                || teams.isEmpty()
                || participants.isEmpty()) return false;
        var ids = new HashSet<Integer>();
        var members = new HashSet<UUID>();
        for (var team : teams) {
            if (team == null
                    || !ids.add(team.getId())
                    || Collections.disjoint(team.getMembers(), participants)) return false;
            for (var id : team.getMembers()) if (id == null || !members.add(id)) return false;
        }
        if (!members.containsAll(participants)
                || new HashSet<>(participants).size() != participants.size()
                || paired() && teams.size() != 2) return false;
        var selected = SubArenaSupport.resolve(this, pendingSelection(), teams.size());
        validateSubArenas(
                selected, pendingSelection().capacityOverride() ? selected.size() : teams.size());
        if (isFormalEventRun() && gameTypeEnum.internalArenas()) {
            int round = getExecutionContext().roundNumber();
            String name = mapDefinition().getConfigName();
            var plan = plugin.getScheduleManager().selection(gameTypeEnum);
            if (plan != null) plan.verifyArenas(round, name, selected);
            plugin.getLogger().info("round=" + round + " map=" + name + " arenas=" + selected);
        }
        var owner = currentRun();
        try {
            if (!beginLoading(
                    () -> {
                        newSessionResources();
                        var request =
                                new SessionContext<>(
                                        this,
                                        gameConfig,
                                        getExecutionContext(),
                                        teams,
                                        participants,
                                        selected,
                                        introductionRequested());
                        var session = Objects.requireNonNull(factory.create(request));
                        if (session.slot() != this
                                || session.run() != currentRun()
                                || session.closed()
                                || paired() != (session instanceof PairedMatchSession<?>))
                            throw new IllegalArgumentException("Incompatible match session");
                        activeSession = session;
                        session.attach();
                    })) return false;
            var started = activeSession;
            startGamePreparationAfterPreload();
            return started != null && started.current();
        } catch (RuntimeException failure) {
            if (!owner.isCurrent()) throw failure;
            if (getGameStageEnum() == GameStageEnum.WAITING) {
                plugin.getGameManager().getEventRouter().unbind(this);
                releaseSession();
            } else abortAndReset();
            throw failure;
        }
    }

    /** Resources are captured once by the new session. All callbacks use that run's identity. */
    public record Resources(
            PhaseGraph<GameStageEnum> phases,
            GameTimerBar timer,
            CountdownBlockDisappearance blocks,
            RoundClock clock,
            RoundTasks tasks,
            SpatialTriggerTrait triggers,
            KitAndEquipmentTrait kits) {}

    public final Resources sessionResources() {
        return new Resources(
                configuredPhases(),
                timerBar,
                countdownBlockDisappearance,
                roundClock(),
                roundTasks(),
                triggers(),
                kits());
    }

    public final void intermission(MatchSession<C> owner) {
        if (activeSession == owner) transitionTo(GameStageEnum.STOPPING);
    }

    public final void countdown(
            MatchSession<C> owner,
            int seconds,
            String gameTitle,
            String startTitle,
            String subtitle,
            Runnable action) {
        if (activeSession == owner)
            startFinalCountdown(seconds, gameTitle, startTitle, subtitle, action);
    }

    public final void settle(MatchSession<C> owner, Event result, Runnable publish) {
        if (activeSession != owner || isPostGamePending()) return;
        beginPostGameSettlement();
        if (activeSession == owner) owner.onSettlementStarted();
        if (activeSession == owner) settleLocalGame(result, publish);
    }

    public final CompletableFuture<Boolean> stopAndRestore(boolean retry) {
        return currentRun().stopAndRestore(retry);
    }

    @Override
    protected final void releaseSession() {
        var previous = activeSession;
        if (previous == null) return;
        activeSession = null;
        detachGraph();
        previous.close();
    }

    @Override
    public Collection<UUID> getParticipantUniqueIds() {
        var session = activeSession;
        return session == null ? List.of() : session.participants();
    }

    @Override
    public boolean notAreaPlayer(Player player) {
        var session = activeSession;
        return session == null || !session.contains(player.getUniqueId());
    }

    public List<ChampionshipTeam> getGameTeams() {
        var session = activeSession;
        return session == null ? List.of() : session.teams();
    }

    public ChampionshipTeam getRightChampionshipTeam() {
        var teams = getGameTeams();
        return teams.isEmpty() ? null : teams.getFirst();
    }

    public ChampionshipTeam getLeftChampionshipTeam() {
        var teams = getGameTeams();
        return teams.size() < 2 ? null : teams.get(1);
    }

    public ChampionshipTeam getMatchWinner() {
        return activeSession instanceof PairedMatchSession<?> pair ? pair.getMatchWinner() : null;
    }

    public void removeRuntimePlayers(Set<UUID> leaving) {
        if (activeSession instanceof MultiTeamMatchSession<?> multi)
            multi.removeRuntimePlayers(leaving);
    }

    @Override
    protected void forEachSettlementRecipient(BiConsumer<UUID, ChampionshipTeam> submit) {
        if (activeSession != null) activeSession.submitRecipients(settlementRecipients(), submit);
        else super.forEachSettlementRecipient(submit);
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        return activeSession == null ? List.of() : activeSession.preloadLocations();
    }

    @Override
    protected boolean sharesOverlappingTrackCoordinates() {
        return activeSession != null && activeSession.venue() instanceof MultiplexedTrackVenue;
    }

    @Override
    protected void onLoading() {
        if (activeSession != null) activeSession.open();
    }

    @Override
    protected void prepareMountedRun() {
        if (activeSession != null) activeSession.worldsReady();
    }

    @Override
    protected void prepareArena() {
        if (activeSession != null) activeSession.prepareArena();
    }

    @Override
    protected void startFormalPreparation() {
        if (activeSession != null) activeSession.prepare();
    }

    @Override
    public void endGame() {
        if (activeSession != null && isSettlementAllowed()) activeSession.settle();
    }

    @Override
    protected void onPostGameSettlement(boolean nextEventRound) {
        if (activeSession != null) activeSession.onPostGameSettlement(nextEventRound);
    }

    @Override
    public void resetArea() {
        if (activeSession != null) activeSession.resetArena();
    }

    @Override
    public void handlePlayerJoin(Player player) {
        if (activeSession != null) activeSession.handlePlayerJoin(player);
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        if (activeSession != null) activeSession.handlePlayerQuit(event);
    }

    @Override
    public void handlePlayerDeath(PlayerDeathEvent event) {
        if (activeSession != null) activeSession.handlePlayerDeath(event);
    }

    @Override
    public boolean managesRecipeBook(Player player) {
        return activeSession != null && activeSession.managesRecipeBook(player);
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        return activeSession == null || activeSession.freezeMovementDuringCountdown();
    }

    @Override
    public boolean allowsIntroductionWorldInteraction(Player player) {
        return activeSession != null && activeSession.allowsIntroductionWorldInteraction(player);
    }

    @Override
    protected boolean isInteractiveIntroduction() {
        return activeSession != null && activeSession.interactiveIntroduction();
    }

    @Override
    protected void onIntroductionStarted() {
        if (activeSession != null) activeSession.onIntroductionStarted();
    }

    @Override
    protected void onIntroductionStopped() {
        if (activeSession != null) activeSession.onIntroductionStopped();
    }

    public final Location introductionSpawn(Player player) {
        return resolveParticipantIntroductionSpawn(player);
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        if (activeSession != null) activeSession.contributeSidebar(sidebar);
    }

    @Override
    public boolean providesLocatorBar() {
        return activeSession != null && activeSession.providesLocatorBar();
    }

    @Override
    public int locatorArenaOf(UUID id) {
        return activeSession == null ? -1 : activeSession.locatorArenaOf(id);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return activeSession == null
                ? getGameConfig().getSpectatorSpawnPoint()
                : activeSession.spectatorSpawn();
    }

    @Override
    public boolean notInArea(Location at) {
        return activeSession == null ? super.notInArea(at) : !activeSession.inside(at);
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        return activeSession == null ? Map.of() : activeSession.spectatorArenaLocations();
    }

    @Override
    public Map<String, Location> namedSpectatorLocations() {
        return activeSession == null ? Map.of() : activeSession.namedSpectatorLocations();
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return activeSession == null ? area : activeSession.spectatorDisplayName(area, token);
    }

    @Override
    public boolean hasTeamBaseMenu() {
        return activeSession != null && activeSession.hasTeamBaseMenu();
    }

    @Override
    public Map<ChampionshipTeam, Location> spectatorTeamBases() {
        return activeSession == null ? Map.of() : activeSession.spectatorTeamBases();
    }

    public final boolean hasCapacityOverride() {
        return pendingSelection().capacityOverride();
    }
}

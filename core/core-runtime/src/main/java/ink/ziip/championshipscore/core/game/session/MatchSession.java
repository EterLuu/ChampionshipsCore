package ink.ziip.championshipscore.core.game.session;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.event.*;
import ink.ziip.championshipscore.core.game.flow.*;
import ink.ziip.championshipscore.core.game.framework.*;
import ink.ziip.championshipscore.core.game.instance.*;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.spectate.*;
import ink.ziip.championshipscore.core.game.spectate.SpectatorFocus;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

/**
 * One admission. The slot supplies its projected configuration and the shared lifecycle machinery.
 * Game code registers session handlers in onOpen and phase-local handlers through phaseEvents.
 */
public abstract class MatchSession<C extends BaseGameConfig>
        implements AutoCloseable,
                SidebarContributor<SidebarContribution>,
                InteractiveArenaListener,
                LocatorBarProvider,
                SpectateMenuDescriptor<ChampionshipTeam> {
    protected final ArenaSlot<C> slot;
    protected final RuntimePlugin plugin;
    protected final C config;
    protected final GameRun run;
    protected final GameExecutionContext context;
    protected final List<Integer> activeSubArenas;
    protected final PhaseGraph<GameStageEnum> phases;
    protected final EventScope events;
    protected final GameTimerBar timerBar;
    protected final GameAudience audience;
    protected final ParticipantRecovery recovery;
    protected final CountdownBlockDisappearance countdownBlocks;
    protected final SpatialTriggerTrait triggers;
    protected final KitAndEquipmentTrait kits;
    protected final RespawnAndSpectateTrait respawns;
    protected final BoutFlow flow;
    private final RoundClock clock;
    private final RoundTasks tasks;
    private final List<ChampionshipTeam> teams;
    private final Set<UUID> roster;
    private boolean closed;
    private boolean settling;
    private VenueLayout venue;

    protected MatchSession(SessionContext<C> request, BoutFlow flow) {
        slot = request.slot();
        plugin = slot.plugin();
        config = request.config();
        context = request.context();
        this.flow = Objects.requireNonNull(flow);
        teams = request.teams();
        roster = new LinkedHashSet<>(request.participants());
        activeSubArenas = request.activeSubArenas();
        run = slot.currentRun();
        var resources = slot.sessionResources();
        phases = resources.phases();
        timerBar = resources.timer();
        clock = resources.clock();
        tasks = resources.tasks();
        triggers = resources.triggers();
        kits = resources.kits();
        respawns = slot.recoveryMechanic();
        countdownBlocks = resources.blocks();
        audience = slot.audience();
        recovery = slot.recovery();
        events = new EventScope(plugin.getGameManager().getEventRouter(), run);
    }

    public final ArenaSlot<C> slot() {
        return slot;
    }

    public final GameRun run() {
        return run;
    }

    public final List<ChampionshipTeam> teams() {
        return teams;
    }

    public final List<UUID> participants() {
        return List.copyOf(roster);
    }

    public final boolean contains(UUID id) {
        return roster.contains(id);
    }

    protected final void revoke(Set<UUID> ids) {
        roster.removeAll(ids);
    }

    public final List<Integer> activeSubArenas() {
        return activeSubArenas;
    }

    public final boolean current() {
        return !closed && run.isCurrent() && slot.activeSession() == this;
    }

    public final boolean closed() {
        return closed;
    }

    public final GameStageEnum stage() {
        return phases.current();
    }

    public final EventScope events() {
        return events;
    }

    public final void attach() {
        if (!current()) throw new IllegalStateException("Detached session");
        phases.attach(new MatchProtectionTrait(plugin, slot, events));
    }

    public final void open() {
        if (!current() || stage() != GameStageEnum.LOADING)
            throw new IllegalStateException("Expected a loading session");
        onOpen();
    }

    protected void onOpen() {}

    public final EventScope phaseEvents(GameStageEnum phase) {
        if (!current() || phases.current() != phase)
            throw new IllegalStateException("Inactive phase");
        var scope = events.childScope();
        phases.onCleanup(scope::close);
        return scope;
    }

    /** Mounted locations are deliberately resolved after world readiness. */
    public final void worldsReady() {
        onWorldsReady();
        venue = createVenue();
    }

    protected void onWorldsReady() {}

    /** Override to build roster-dependent geometry such as team plots. */
    protected VenueLayout createVenue() {
        return slot.venue();
    }

    public final VenueLayout venue() {
        return venue == null ? createVenue() : venue;
    }

    public Collection<Location> preloadLocations() {
        return venue().preloadLocations(activeSubArenas);
    }

    public boolean inside(Location at) {
        return venue().contains(at, activeSubArenas);
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        return venue().spectatorLocations(activeSubArenas);
    }

    public Location spectatorSpawn() {
        return spectatorArenaLocations().values().stream()
                .findFirst()
                .orElseGet(config::getSpectatorSpawnPoint);
    }

    public int remainingSeconds() {
        return clock.remaining();
    }

    public Location lessonSpawn() {
        return null;
    }

    public boolean allowsSpectator(Location at) {
        return inside(at);
    }

    private final SpectatorFocusResolver focus = new SpectatorFocusResolver(this);

    public final SpectatorFocusResolver focus() {
        return focus;
    }

    public Map<Integer, Location> focusLocations() {
        if (this instanceof PairedMatchSession<?> && spectatorSpawn() != null)
            return Map.of(slot.getCopyIndex(), spectatorSpawn());
        return spectatorArenaLocations();
    }

    public ChampionshipTeam stationTeam(int arena) {
        if (!(venue() instanceof TeamLaneVenue)) return null;
        int index = activeSubArenas.indexOf(arena);
        return index < 0 || index >= teams.size() ? null : teams.get(index);
    }

    public boolean focusContains(int arena, Location at) {
        return venue() instanceof PartitionedGridVenue
                ? venue().contains(at, List.of(arena))
                : inside(at);
    }

    /** Display-only estimates. Settlement always reads the slot ledger directly. */
    public Optional<Map<UUID, Double>> provisionalScores() {
        return Optional.empty();
    }

    protected final void forFocused(
            java.util.function.Predicate<SpectatorFocus> selected,
            java.util.function.Consumer<Player> send) {
        plugin.getGameManager().getSpectatorManager().forFocused(slot, selected, send);
    }

    protected final void forTeam(ChampionshipTeam team, java.util.function.Consumer<Player> send) {
        for (UUID id : team.getMembers()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && isGameplayParticipant(player)) send.accept(player);
        }
        forFocused(
                focus ->
                        team.equals(focus.team())
                                || (focus.player() != null
                                        && team.getMembers().contains(focus.player())),
                send);
    }

    public int focusArena(UUID player) {
        if (slot.getGameTypeEnum().pairedCopies()) return slot.getCopyIndex();
        if (venue() instanceof TeamLaneVenue || hasTeamBaseMenu()) {
            for (int i = 0; i < teams.size(); i++)
                if (teams.get(i).getMembers().contains(player))
                    return hasTeamBaseMenu() ? i : activeSubArenas.get(i % activeSubArenas.size());
        }
        return -1;
    }

    public ChampionshipTeam inspectedTeam(UUID viewer) {
        return null;
    }

    public Location spectatorHub() {
        return spectatorSpawn();
    }

    public Map<String, Object> spectatorBaseMetrics(ChampionshipTeam team) {
        return Map.of();
    }

    public Set<Integer> spectatorToolSlots() {
        return Set.of();
    }

    public boolean handleSpectatorTool(Player player, SpectatorControlAction action) {
        return false;
    }

    public void showSpectatorOverlay(Player player) {}

    public void clearSpectatorOverlay(Player player) {}

    public boolean interactiveIntroduction() {
        return false;
    }

    public boolean allowsIntroductionWorldInteraction(Player player) {
        return false;
    }

    public boolean freezeMovementDuringCountdown() {
        return true;
    }

    public void onIntroductionStarted() {}

    public void onIntroductionStopped() {}

    public void prepareArena() {}

    public final void prepare() {
        if (current()) flow.prepare(this);
    }

    public void prepareBout(int index) {
        countdownToBout(index, 5);
    }

    public final void countdownToBout(int index, int seconds) {
        var game = slot.getGameTypeEnum();
        startFinalCountdown(
                seconds,
                game.toString(),
                game.toString(),
                game.englishName(),
                () -> onProgress(index));
    }

    protected void onProgress(int index) {}

    protected final void startFinalCountdown(
            int seconds, String title, String startTitle, String subtitle, Runnable start) {
        if (current())
            slot.countdown(
                    this,
                    seconds,
                    title,
                    startTitle,
                    subtitle,
                    () -> {
                        if (current()) start.run();
                    });
    }

    public final void intermission() {
        if (current()) slot.intermission(this);
    }

    public final void finishBout() {
        if (current()) flow.finishBout(this);
    }

    protected final RoundClock roundClock() {
        return clock;
    }

    protected final RoundTasks roundTasks() {
        return tasks;
    }

    protected final void eachGameTick(long delay, Runnable action) {
        tasks.repeat(GameStageEnum.PROGRESS, delay, 1L, action);
    }

    protected final void laterInGame(long delay, Runnable action) {
        tasks.later(GameStageEnum.PROGRESS, delay, action);
    }

    /** Recheck play eligibility in delayed callbacks and spatial scans. */
    public final boolean isGameplayParticipant(UUID id) {
        return current() && slot.isGameplayParticipant(id);
    }

    public final boolean isGameplayParticipant(Player player) {
        return current() && slot.isGameplayParticipant(player);
    }

    public final void addPlayerPoints(UUID id, double amount) {
        if (current() && contains(id)) slot.addPlayerPoints(id, amount);
    }

    public final void addPlayerPoints(UUID id, double amount, @Nullable String reason) {
        if (current() && contains(id)) slot.addPlayerPoints(id, amount, reason);
    }

    /** Splits {@code totalTeamPoints} evenly across active participants of {@code team}. */
    public final void addSharedTeamPoints(
            ChampionshipTeam team, double totalTeamPoints, @Nullable String reason) {
        if (!current() || team == null || team.getMembers().isEmpty() || totalTeamPoints <= 0)
            return;
        List<UUID> activeRecipients = team.getMembers().stream().filter(this::contains).toList();
        if (activeRecipients.isEmpty()) return;
        slot.addSharedTeamPoints(team, activeRecipients, totalTeamPoints, reason);
    }

    public void handlePlayerDeath(PlayerDeathEvent event) {}

    public void handlePlayerQuit(PlayerQuitEvent event) {}

    public void handlePlayerJoin(Player player) {}

    public void submitRecipients(Set<UUID> recipients, BiConsumer<UUID, ChampionshipTeam> submit) {
        for (var id : recipients) submit.accept(id, null);
    }

    protected abstract Event result();

    /** Score while live state is still available, before the END transition seals this run. */
    protected void beforeSettlement() {}

    /** Restore participants after phase tasks and gameplay actions have been retired. */
    public void onSettlementStarted() {
        recovery.stabilizeForSettlement();
    }

    public final int boutIndex() {
        return flow.index();
    }

    protected void publishResult() {}

    public final void settle() {
        if (!current() || settling || slot.isPostGamePending()) return;
        settling = true;
        try {
            beforeSettlement();
            if (current() && !slot.isPostGamePending())
                slot.settle(this, result(), this::publishResult);
        } finally {
            settling = false;
        }
    }

    /** Called before the roster is released, including inter-round handoffs. */
    public void onPostGameSettlement(boolean nextEventRound) {}

    public void resetArena() {}

    protected void onClose() {}

    public final CompletableFuture<Boolean> stopAndRestore(boolean retry) {
        return run.stopAndRestore(retry);
    }

    public final CompletableFuture<Boolean> abortAndReset() {
        return current() ? slot.abortAndReset() : run.restoration();
    }

    /** Direct close requests abort. Once detached, all cleanup remains local to this admission. */
    @Override
    public final void close() {
        if (closed) return;
        if (current()) {
            abortAndReset();
            return;
        }
        closed = true;
        ResourceCleanup.run(
                events::close, phases::dispose, clock::cancel, timerBar::clear, this::onClose);
    }
}

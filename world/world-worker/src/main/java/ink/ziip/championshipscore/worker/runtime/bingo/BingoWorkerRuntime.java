package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoPermanentEffectService;
import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.BingoMilestones;
import ink.ziip.championshipscore.platform.bukkit.hud.ActionBarCompositor;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.bingo.BingoManifestHasher;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.preparation.WorkerPreparation;
import ink.ziip.championshipscore.worker.preparation.WorkerPreparationEffects;
import ink.ziip.championshipscore.worker.preparation.WorkerRecipeBook;
import ink.ziip.championshipscore.worker.presentation.WorkerResultDisplay;
import ink.ziip.championshipscore.worker.presentation.WorkerSidebar;
import ink.ziip.championshipscore.worker.presentation.WorkerTheme;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime.Settlement;
import ink.ziip.championshipscore.worker.session.WorkerManifestValidation;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerSessionAudience;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;

import net.kyori.adventure.text.Component;

import org.bukkit.Instrument;
import org.bukkit.NamespacedKey;
import org.bukkit.Note;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.Set;
import java.util.UUID;

/** Owns all Bingo-specific state for exactly one worker round. */
public final class BingoWorkerRuntime implements WorkerGameRuntime {
    private final MatchManifest manifest;
    private final WorkerBoard board;
    private final SpectatorControlsPresentation controls;
    private WorkerMatchSession host;
    private WorkerCards cards;
    private WorkerProgress progress;
    private WorkerSidebar sidebar;
    private WorkerPreparation preparation;
    private MovementAuthority movement;
    private Set<NamespacedKey> recipes = Set.of();
    private final WorkerRecipeBook recipeBook = new WorkerRecipeBook();

    public BingoWorkerRuntime(MatchManifest manifest) {
        this.manifest = manifest;
        var validated = WorkerManifestValidation.validate(manifest);
        board = validated.board();
        controls = validated.controls();
    }

    public static BingoWorkerRuntime of(WorkerMatchSession session) {
        return session.runtime() instanceof BingoWorkerRuntime bingo ? bingo : null;
    }

    public WorkerBoard board() {
        return board;
    }

    public WorkerCards cards() {
        return cards;
    }

    public WorkerProgress progress() {
        return progress;
    }

    public WorldMatchPresentation presentation() {
        return manifest.runtimeRules().presentation();
    }

    public SpectatorControlsPresentation controls() {
        return controls;
    }

    @Override
    public void bind(
            WorkerMatchSession session,
            WorkerConfig config,
            MovementAuthority movement,
            PlatformScheduler scheduler,
            WorkerTeamScatterService scatter) {
        host = session;
        this.movement = movement;
        var plugin = session.plugin();
        this.cards =
                new WorkerCards(
                        new NamespacedKey(plugin, "bingo_card"),
                        manifest,
                        (team, player) -> new WorkerCardMapRenderer(manifest, team, player, board),
                        ink.ziip.championshipscore.platform.bukkit.map.PacketMapSender
                                .PACKET_EVENTS);
        this.preparation =
                new WorkerPreparation(
                        new WorkerPreparationEffects(
                                session, plugin, config, manifest, scheduler, scatter),
                        manifest.runtimeRules().introductionSeconds(),
                        manifest.runtimeRules().start().preparationSeconds(),
                        manifest.runtimeRules().start().finalCountdownSeconds());
        this.sidebar = new WorkerSidebar(manifest, warning -> plugin.getLogger().warning(warning));
        this.progress =
                new WorkerProgress(
                        session,
                        board,
                        scheduler,
                        BingoPermanentEffectService.parse(
                                manifest.runtimeRules().start().permanentEffects(),
                                warning ->
                                        plugin.getLogger().warning("Bingo manifest: " + warning)));
    }

    public void recipes(Set<NamespacedKey> keys) {
        recipes = keys;
    }

    @Override
    public Countdown countdown(
            WorkerMatchSession session,
            ink.ziip.championshipscore.worker.session.WorkerMatchClock clock,
            MatchManifest manifest) {
        return new BingoCountdown(this, session, clock, manifest);
    }

    public void joined(Player player) {
        cards.forget(player.getUniqueId());
    }

    public void ready(Player player, PlayerSnapshot role) {
        if (recipes != null
                && !recipes.isEmpty()
                && role.role() == ParticipantRole.PLAYER
                && host.connected(player, role)) recipeBook.enter(player, recipes);
    }

    public void quit(Player player) {
        if (recipes != null && !recipes.isEmpty()) recipeBook.leave(player);
    }

    public void forget(UUID id) {
        cards.resetSelection(id);
        cards.forget(id);
        progress.playerLeft(id);
    }

    public boolean requiredArrival(PlayerSnapshot role, boolean retained) {
        return manifest.requiresArrival(role, retained);
    }

    public boolean introducing() {
        return preparation != null && preparation.introducing();
    }

    public boolean placementReady() {
        return preparation != null && preparation.readyForPlacement();
    }

    public boolean spectatorIntroduction() {
        return introducing()
                && manifest.runtimeRules().introductionMode() == BingoIntroductionMode.SPECTATOR;
    }

    public boolean supportsHandoff() {
        return true;
    }

    public boolean clearDrops() {
        return manifest.scoring().variant().difficulty().clearsInventoryOnDeath();
    }

    public void constrain(PlayerMoveEvent event) {
        ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoCountdownMovement.constrain(
                event);
    }

    public boolean prepare(WorkerMatchSession host) {
        if (!manifest.configHash().equals(BingoManifestHasher.hash(manifest))) return false;
        cards.createViews();
        return true;
    }

    public void start(WorkerMatchSession host) {
        preparation.start(
                manifest.runtimeRules().showIntroduction()
                        && !manifest.runtimeRules().introductionRules().isEmpty());
    }

    public void running(WorkerMatchSession host) {
        Component startTitle = host.audience().message("bingo.game-start-title");
        Component startSubtitle = host.audience().message("bingo.game-start-subtitle");
        host.audience()
                .forEachOnlineParticipant(
                        (player, snapshot) -> {
                            if (host.state() != MatchState.RUNNING) return;
                            player.sendActionBar(
                                    host.audience()
                                            .message(
                                                    "game.start-action-bar",
                                                    "%game%",
                                                    host.audience().gameName()));
                            WorkerSessionAudience.showTitle(
                                    player, startTitle, startSubtitle, 1, 20, 1);
                            player.playNote(
                                    player.getLocation(),
                                    Instrument.BIT,
                                    Note.natural(1, Note.Tone.C));
                        });
    }

    // Guarded by the runtime lock, including access from different entity regions.
    private final ActionBarCompositor progressBars = new ActionBarCompositor();

    public synchronized void progressStatus(Player player, Component status) {
        player.sendActionBar(progressBars.ambient(player.getUniqueId(), status));
    }

    public synchronized void milestone(Player player, BingoMilestones.Step step, Component task) {
        var presentation = presentation();
        String raw = presentation.messages().get("bingo.task-progress");
        if (raw == null) return; // A frozen match created by an older Core still scores normally.
        var template = WorkerTheme.format(presentation).parse(raw);
        player.sendActionBar(
                progressBars.pushToast(
                        player.getUniqueId(), "bingo-progress", step.render(template, task)));
        step.play(player);
    }

    public void kit(Player player, PlayerSnapshot snapshot, TeamSnapshot team) {
        BingoStarterKitService.ensureKitAndCard(
                player,
                () -> {
                    WorkerStarterKit.give(
                            movement,
                            player,
                            team,
                            presentation(),
                            manifest.scoring().variant().remix(),
                            manifest.runMode() == MatchRunMode.DAILY);
                },
                () -> cards.ensureCard(player, team.id()));
        progress.prepare(player);
    }

    public Settlement decide(String reason) {
        WorkerOutcome result = board.finish(reason);
        return new Settlement(
                result.attributes(),
                () -> {
                    host.audience().forEachOnlineParticipant(cards::push);
                    WorkerResultDisplay.show(host, result);
                });
    }

    public void close() {
        if (preparation != null) preparation.close();
    }

    public void detach() {
        if (cards != null) cards.closeViews();
    }

    public void hide(Player player) {
        sidebar.hide(player);
    }

    public void show(Player player, PlayerSnapshot viewer) {
        sidebar.show(player);
        sidebar.render(
                player,
                viewer,
                board.sidebarSnapshot(),
                host.state(),
                cards.selectedTeam(viewer.uuid()));
    }

    public void updateSidebar() {

        var currentState = host.state();
        var result = board.sidebarSnapshot();
        host.audience()
                .forEachOnlineParticipant(
                        (player, snapshot) -> {
                            if (host.state() == currentState) {
                                cards.push(player, snapshot);
                                sidebar.render(
                                        player,
                                        snapshot,
                                        result,
                                        currentState,
                                        cards.selectedTeam(snapshot.uuid()));
                            }
                        });
    }
}

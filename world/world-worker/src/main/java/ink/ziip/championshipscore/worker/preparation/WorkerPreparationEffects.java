package ink.ziip.championshipscore.worker.preparation;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorProtocolGateway;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerSessionAudience;
import ink.ziip.championshipscore.worker.world.WorkerTeamScatterService;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.text.Component;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;

/** Presentation and player operations for the session-owned preparation flow. */
public final class WorkerPreparationEffects implements WorkerPreparation.Host {
    private final WorkerMatchSession session;
    private final Plugin plugin;
    private final WorkerConfig config;
    private final MatchManifest manifest;
    private final PlatformScheduler scheduler;
    private final WorkerTeamScatterService scatter;

    public WorkerPreparationEffects(
            WorkerMatchSession session,
            Plugin plugin,
            WorkerConfig config,
            MatchManifest manifest,
            PlatformScheduler scheduler,
            WorkerTeamScatterService scatter) {
        this.session = session;
        this.plugin = plugin;
        this.config = config;
        this.manifest = manifest;
        this.scheduler = scheduler;
        this.scatter = scatter;
    }

    @Override
    public boolean valid() {
        return plugin.isEnabled() && session.state() == MatchState.COUNTDOWN;
    }

    @Override
    public Runnable later(Runnable action, long ticks) {
        ScheduledTask task = scheduler.runGlobalLater(action, ticks);
        return () -> task.cancel();
    }

    @Override
    public void execute(Runnable action) {
        scheduler.runGlobal(action);
    }

    private void placeWaitingPlayers(
            BooleanSupplier current,
            Location destination,
            java.util.function.BiConsumer<Player, PlayerSnapshot> action) {
        forEachPreparationPlayer(
                current,
                (player, snapshot) -> {
                    var placement =
                            destination == null || destination.getWorld() == null
                                    ? CompletableFuture.completedFuture(false)
                                    : SpectatorProtocolGateway.teleportAsync(
                                            plugin, player, destination);
                    session.recovery()
                            .afterPlacement(
                                    player,
                                    snapshot,
                                    placement,
                                    current,
                                    () -> {
                                        if (player.getWorld() == destination.getWorld())
                                            action.accept(player, snapshot);
                                    })
                            .exceptionally(
                                    error -> {
                                        plugin.getLogger()
                                                .log(
                                                        Level.WARNING,
                                                        "Bingo waiting placement failed",
                                                        error);
                                        return false;
                                    });
                });
    }

    @Override
    public void introduction(BooleanSupplier current) {
        placeWaitingPlayers(
                current,
                session.introductionLocation(),
                (player, snapshot) -> {
                    if (snapshot.role() == ParticipantRole.PLAYER)
                        session.recovery().waitingMode(player, true);
                    else session.spectators().applySpectatorState(player);
                    var presentationMessages = manifest.runtimeRules().presentation().messages();
                    Component introSubtitle =
                            presentationMessages.containsKey("game.introduction-subtitle")
                                    ? message(
                                            "game.introduction-subtitle",
                                            "%game_en%",
                                            presentationMessages.getOrDefault(
                                                    "game.name-en", "Bingo"))
                                    : Component.empty();
                    WorkerSessionAudience.showTitle(
                            player,
                            message(
                                    "game.introduction-title",
                                    "%game%",
                                    session.audience().gameName()),
                            introSubtitle,
                            1,
                            100,
                            1);
                });
    }

    @Override
    public void introductionTick(int elapsedSeconds, BooleanSupplier current) {
        int duration = manifest.runtimeRules().introductionSeconds();
        int section =
                WorkerPresentationService.sectionAt(
                        elapsedSeconds,
                        duration,
                        manifest.runtimeRules().introductionRules().size());
        if (section >= 0) {
            List<String> lines = manifest.runtimeRules().introductionRules().get(section);
            forEachPreparationPlayer(
                    current,
                    (player, snapshot) -> {
                        WorkerPresentationService.sendSection(
                                player, lines, manifest.runtimeRules().presentation());
                        player.playSound(
                                player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, .26F, 1F);
                    });
        }
        if (elapsedSeconds >= duration) return;
        int remaining = duration - elapsedSeconds;
        Component preparation =
                message(
                        "game.preparation-countdown",
                        "%game%",
                        session.audience().gameName(),
                        "%time%",
                        WorkerPresentationService.bossBarTime(
                                manifest.runtimeRules().presentation(), remaining));
        session.clock().show(preparation, remaining, duration);
    }

    @Override
    public void preparation(BooleanSupplier current) {
        Component preparationMessage = message("bingo.start-preparation");
        Component preparationTitle = message("bingo.start-preparation-title");
        Component preparationSubtitle = message("bingo.start-preparation-subtitle");
        Location destination = session.spectatorLocation();
        placeWaitingPlayers(
                current,
                destination,
                (player, snapshot) -> {
                    if (snapshot.role() == ParticipantRole.SPECTATOR) {
                        session.spectators().applySpectatorState(player);
                    } else {
                        session.spectators().clearMode(player);
                        player.getInventory().clear();
                        PlayerStateService.clearEffects(player);
                        player.setGameMode(GameMode.ADVENTURE);
                        player.setInvulnerable(false);
                        player.setFlying(false);
                        player.setAllowFlight(false);
                        PlayerStateService.resetVitals(player);
                        PlayerStateService.resetExperience(player);
                    }
                    player.sendMessage(preparationMessage);
                    WorkerSessionAudience.showTitle(
                            player, preparationTitle, preparationSubtitle, 1, 20, 1);
                });
    }

    @Override
    public void preparationTick(int remaining, BooleanSupplier current) {
        Component preparation =
                message(
                        "game.preparation-countdown",
                        "%game%",
                        session.audience().gameName(),
                        "%time%",
                        WorkerPresentationService.bossBarTime(
                                manifest.runtimeRules().presentation(), remaining));
        session.clock()
                .show(preparation, remaining, manifest.runtimeRules().start().preparationSeconds());
    }

    @Override
    public CompletionStage<Void> findTeamSpawns() {
        String scatterWorld =
                manifest.scoring().variant().remix() == BingoRemix.NETHER
                        ? session.worlds().nether()
                        : session.worlds().overworld();
        World world = plugin.getServer().getWorld(scatterWorld);
        if (world == null) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("overworld-unavailable-before-scatter"));
        }
        BingoWorldRules.setStartTime(world);
        List<Integer> playingTeams =
                session.roster().stream()
                        .filter(snapshot -> snapshot.role() == ParticipantRole.PLAYER)
                        .map(PlayerSnapshot::teamId)
                        .distinct()
                        .toList();
        return scatter.prepareAsync(
                world, playingTeams, manifest.runtimeRules().start().scatterMaxTries());
    }

    @Override
    public CompletionStage<Void> scatter(BooleanSupplier current) {
        session.audience().requestSidebarUpdate();
        // Snapshot the connections after the search. Players who rejoined during it must
        // receive their kit and take part in the same placement as the rest of the roster.
        List<CompletableFuture<Void>> placements = new ArrayList<>();
        for (PlayerSnapshot snapshot : session.roster()) {
            Player player = session.onlinePlayer(snapshot.uuid());
            if (player == null) continue;
            BooleanSupplier connected =
                    () -> session.currentPreparationPlayer(current, player, snapshot);
            placements.add(
                    scheduler
                            .supplyEntity(player, () -> place(player, snapshot, connected))
                            .thenCompose(
                                    result ->
                                            result == null
                                                    ? CompletableFuture.completedFuture(null)
                                                    : result));
        }
        return CompletableFuture.allOf(placements.toArray(CompletableFuture[]::new));
    }

    private CompletableFuture<Void> place(
            Player player, PlayerSnapshot snapshot, BooleanSupplier connected) {
        if (!connected.getAsBoolean()) return CompletableFuture.completedFuture(null);
        if (snapshot.role() == ParticipantRole.SPECTATOR) {
            session.spectators().applySpectatorState(player);
            return CompletableFuture.completedFuture(null);
        }
        return session.recovery()
                .afterPlacement(
                        player,
                        snapshot,
                        scatter.teleportAsync(player, snapshot.teamId(), connected)
                                .thenApply(unused -> true),
                        connected,
                        () -> session.recovery().prepareOnce(player, snapshot))
                .thenApply(ignored -> (Void) null)
                .toCompletableFuture();
    }

    @Override
    public void countdown(int remaining, BooleanSupplier current) {
        Component title =
                message("game.start-countdown-title", "%time%", Integer.toString(remaining));
        Component subtitle =
                message("game.start-countdown-subtitle", "%game%", session.audience().gameName());
        forEachPreparationPlayer(
                current,
                (player, snapshot) -> {
                    WorkerSessionAudience.showTitle(player, title, subtitle, 1, 20, 1);
                    if (remaining <= SoundCueProfile.COUNTDOWN_BEEPS)
                        SoundCueProfile.countdown(remaining).play(player);
                });
    }

    @Override
    public void hideTimer() {
        session.clock().hide();
    }

    @Override
    public void start() {
        session.round().beginRunning();
    }

    @Override
    public void failed(String reason, Throwable failure) {
        plugin.getLogger()
                .log(Level.SEVERE, "Unable to complete Bingo preparation: " + reason, failure);
        session.round().abort(reason);
    }

    private void forEachPreparationPlayer(
            BooleanSupplier current, java.util.function.BiConsumer<Player, PlayerSnapshot> action) {
        session.audience()
                .forEachOnlineParticipant(
                        (player, snapshot) -> {
                            if (session.currentPreparationPlayer(current, player, snapshot))
                                action.accept(player, snapshot);
                        });
    }

    private Component message(String key, String... replacements) {
        return WorkerPresentationService.message(
                manifest.runtimeRules().presentation(), key, replacements);
    }
}

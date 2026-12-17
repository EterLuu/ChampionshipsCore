package ink.ziip.championshipscore.games.bingo.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.games.bingo.game.BingoRoundPlan;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoPermanentEffects;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoStarterKit;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.player.PlayerStateService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.SafeScatterService;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class BingoPlacement {
    private final BingoSession area;
    private final RuntimePlugin plugin;

    BingoPlacement(BingoSession area, RuntimePlugin plugin) {
        this.area = area;
        this.plugin = plugin;
    }

    private static final long SCATTER_TIMEOUT_TICKS = 60L * 20L;

    void placeParticipants() {
        area.cancelScatter();
        long generation = area.slot().captureGameGeneration();
        area.scatterManager =
                new SafeScatterService(
                        plugin,
                        player ->
                                area.slot().isCurrentParticipantConnection(generation, player)
                                        && area.isGameplayParticipant(player));
        World world = Bukkit.getWorld(area.slot().getWorldName());
        if (world == null) {
            // The persistent bingo world should have been created at startup; without it we can't
            // play.
            area.missingWorld();
            return;
        }

        var plan =
                BingoRoundPlan.create(
                        plugin.getGameManager().manager(GameModule.BINGO).taskGenerator(),
                        area.slot().getGameConfig(),
                        area.slot().getRunMode(),
                        area.preparedVariant,
                        area.teams());

        area.round = plan.round();
        area.round.onMilestone(
                (player, task, step) -> {
                    CoreMessages.pushToast(
                            player,
                            "bingo-progress",
                            step.render(
                                    LegacyText.component(
                                            MessageConfig.codeText("games.Bingo.task-progress")),
                                    task.data.getName()));
                    step.play(player);
                });
        area.activeVariant = area.round.variant();
        area.activeDuration = plan.duration();
        applyVariantWorldRules();

        area.arrivals = new BingoArrivals();
        area.cardViews.bind(area.round);
        for (Player spectator : area.slot().getOnlineSpectators()) {
            plugin.getGameManager().getSpectatorManager().refreshPresentation(spectator);
        }

        area.permanentEffects =
                BingoPermanentEffects.parse(area.startRules.permanentEffects(), plugin.getLogger());

        List<Player> players = new ArrayList<>();
        for (UUID uuid : area.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && prepareParticipant(player)) players.add(player);
        }

        var placement = area.arrivals;
        area.phaseTasks()
                .later(
                        GameStageEnum.PREPARATION,
                        SCATTER_TIMEOUT_TICKS,
                        () -> {
                            if (area.arrivals == placement && placement.expire()) {
                                area.cancelScatter();
                                area.failPlacement(
                                        new java.util.concurrent.TimeoutException(
                                                "Bingo scatter did not complete within 60"
                                                        + " seconds"));
                            }
                        });
        scatter(players, false);
        placement.afterScatter(
                () -> {
                    if (area.arrivals == placement
                            && generation == area.slot().captureGameGeneration()
                            && !area.slot().isDisposed()
                            && area.stage() == GameStageEnum.PREPARATION)
                        area.beginRunningAfterScatter();
                });
    }

    boolean prepareParticipant(Player player) {
        if (!area.slot().isCurrentParticipantConnection(area.slot().captureGameGeneration(), player)
                || !area.isGameplayParticipant(player)) return false;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return false;
        player.setGameMode(GameMode.SURVIVAL);
        area.arrivals.prepare(
                player.getUniqueId(),
                () -> {
                    PlayerStateService.clearEffects(player);
                    player.getInventory().clear();
                    PlayerStateService.resetExperience(player);
                    PlayerStateService.resetVitals(player);
                    BingoStarterKit.give(
                            plugin.getMovementAuthority(),
                            player,
                            team,
                            area.activeVariant.remix(),
                            area.slot().getRunMode() == GameRunMode.DAILY);
                    area.round.ensureLayoutBaselines(player);
                    area.ensureCardFor(player);
                    area.ensurePermanentEffects(player);
                },
                () -> {
                    area.round.ensureLayoutBaselines(player);
                    area.ensureKitAndCard(player);
                });
        return true;
    }

    void scatter(List<Player> players, boolean retry) {
        var placement = area.arrivals;
        var done = placement.placing(players.stream().map(Player::getUniqueId).toList());
        long generation = area.slot().captureGameGeneration();
        World world =
                area.activeVariant.remix() == BingoRemix.NETHER
                        ? Bukkit.getWorld(WorldManager.BINGO_NETHER)
                        : null;
        if (world == null) world = Bukkit.getWorld(area.slot().getWorldName());
        area.scatterManager.scatterWithResult(
                world,
                players,
                area.startRules.scatterRadius(),
                area.startRules.scatterJitter(),
                area.startRules.scatterMaxTries(),
                rejected -> {
                    if (area.arrivals != placement
                            || generation != area.slot().captureGameGeneration()) return;
                    var failed =
                            rejected.stream()
                                    .filter(
                                            player ->
                                                    area.slot()
                                                                    .isCurrentParticipantConnection(
                                                                            generation, player)
                                                            && player.isOnline()
                                                            && area.isGameplayParticipant(player))
                                    .toList();
                    if (!failed.isEmpty()) retryScatter(placement, failed, retry);
                    done.run();
                });
    }

    private void retryScatter(BingoArrivals placement, List<Player> failed, boolean retried) {
        if (!retried) {
            scatter(failed, true);
            return;
        }
        if (area.stage() == GameStageEnum.PREPARATION) {
            area.failPlacement(
                    new IllegalStateException(
                            "Bingo scatter failed twice for " + failed.size() + " participants"));
            return;
        }
        // A late arrival must not stop a running match or earn progress in the lobby.
        for (Player player : failed) {
            placement.placing(List.of(player.getUniqueId()));
            area.slot()
                    .scheduleGameplayAction(
                            player,
                            () -> {
                                if (area.arrivals == placement) scatter(List.of(player), true);
                            },
                            100L);
        }
    }

    private void applyVariantWorldRules() {
        for (String name :
                new String[] {
                    WorldManager.BINGO_OVERWORLD, WorldManager.BINGO_NETHER, WorldManager.BINGO_END
                }) {
            World variantWorld = Bukkit.getWorld(name);
            if (variantWorld != null)
                BingoWorldRules.applyVariant(variantWorld, area.activeVariant);
        }
    }
}

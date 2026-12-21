package ink.ziip.championshipscore.games.minehunt.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.session.*;
import ink.ziip.championshipscore.games.minehunt.config.MineHuntConfig;
import ink.ziip.championshipscore.games.minehunt.execution.MineHuntManifestFactory;
import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement;
import ink.ziip.championshipscore.platform.bukkit.minehunt.MineHuntMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;

public final class MineHuntSession extends MultiTeamMatchSession<MineHuntConfig>
        implements MineHuntMatch.Host, MineHuntResult {
    private final WorldTriad generation;
    private final MineHuntMatch match;
    private final Map<UUID, Location> logout = new HashMap<>();
    private Runnable closePassage = () -> {};
    private MineHuntSettlement result;

    public MineHuntSession(SessionContext<MineHuntConfig> context) {
        super(context);
        generation = Objects.requireNonNull(config.triad());
        config.worlds().markUsed(generation);
        match =
                new MineHuntMatch(
                        plugin,
                        generation,
                        MineHuntManifestFactory.payload(plugin, teams(), false),
                        this);
    }

    @Override
    public void prepareBout(int index) {
        recovery.resetParticipants();
        match.prepare()
                .toCompletableFuture()
                .copy()
                .orTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
                .whenComplete(
                        (v, error) ->
                                new PlatformScheduler(plugin)
                                        .runGlobal(
                                                () -> {
                                                    if (!current()
                                                            || stage() != GameStageEnum.PREPARATION)
                                                        return;
                                                    if (error != null) slot.failCurrentRun(error);
                                                    else countdownToBout(index, 3);
                                                }));
    }

    @Override
    protected void onProgress(int index) {
        closePassage = config.worlds().openPortals(generation, match);
        match.start();
    }

    public boolean participant(UUID id) {
        return current() && contains(id) && isGameplayParticipant(id);
    }

    public boolean audience(UUID id) {
        return current() && (contains(id) || slot.getSpectatorUniqueIds().contains(id));
    }

    public void eliminated(UUID id) {
        var p = Bukkit.getPlayer(id);
        if (current() && contains(id) && p != null)
            plugin.getGameManager()
                    .getSpectatorManager()
                    .scheduleParticipantSpectator(p, slot, spectatorSpawn(), p.isDead());
    }

    public void broadcast(Component message) {
        var ids = new LinkedHashSet<>(participants());
        ids.addAll(slot.getSpectatorUniqueIds());
        for (var id : ids) {
            var player = Bukkit.getPlayer(id);
            if (player != null && audience(id)) player.sendMessage(message);
        }
    }

    public void settled(MineHuntSettlement settlement) {
        if (!current() || result != null) return;
        result = settlement;
        closePassage.run();
        broadcast(
                ink.ziip.championshipscore.platform.bukkit.text.LegacyText.component(
                        MessageConfig.codeText(
                                settlement.winner() == MineHuntRole.RUNNER
                                        ? "games.MineHunt.runner-win"
                                        : "games.MineHunt.hunter-win")));
        settle();
    }

    public MineHuntSettlement settlement() {
        return result;
    }

    @Override
    public void contributeSidebar(
            ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution view) {
        long seconds = match.elapsedMillis() / 1000;
        view.put(
                "hunt.elapsed",
                String.format(
                        Locale.ROOT,
                        "%02d:%02d:%02d",
                        seconds / 3600,
                        seconds / 60 % 60,
                        seconds % 60));
        view.put("hunt.runners", Integer.toString(match.runners()));
        view.put("hunt.hunters", Integer.toString(match.hunters()));
        view.put(
                "hunt.phase",
                match.freezeSeconds() > 0
                        ? MessageConfig.codeText("games.MineHunt.sidebar.freeze")
                                .replace("%time%", Integer.toString(match.freezeSeconds()))
                        : MessageConfig.codeText("games.MineHunt.sidebar.running"));
    }

    public int remainingSeconds() {
        return (int) (match.elapsedMillis() / 1000);
    }

    @Override
    public void handlePlayerQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        if (contains(player.getUniqueId()) && generation.contains(player.getWorld()))
            logout.put(player.getUniqueId(), player.getLocation().clone());
    }

    @Override
    public void handlePlayerJoin(Player player) {
        var id = player.getUniqueId();
        if (!current() || !contains(id) || stage() != GameStageEnum.PROGRESS) return;
        if (!match.alive(id)) {
            eliminated(id);
            return;
        }
        var location = logout.remove(id);
        if (location == null || !generation.contains(location.getWorld()))
            location = match.spawn(id);
        if (location != null && participant(id)) player.teleportAsync(location);
    }

    @Override
    protected void onRuntimePlayerRemoved(UUID id, Player player) {
        logout.remove(id);
        if (stage() == GameStageEnum.PROGRESS) match.forfeit(id);
        else
            slot.failCurrentRun(
                    new IllegalStateException("MineHunt roster changed during preparation"));
    }

    @Override
    protected void onClose() {
        closePassage.run();
        match.close();
        logout.clear();
        if (plugin.isEnabled() && config.triad() == generation)
            config.worlds()
                    .promote()
                    .whenComplete(
                            (v, error) -> {
                                if (error != null)
                                    plugin.getLogger()
                                            .log(
                                                    java.util.logging.Level.SEVERE,
                                                    "MineHunt generation failed",
                                                    error);
                            });
    }
}

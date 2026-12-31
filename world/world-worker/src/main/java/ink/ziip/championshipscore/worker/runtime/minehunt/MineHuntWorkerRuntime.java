package ink.ziip.championshipscore.worker.runtime.minehunt;

import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement;
import ink.ziip.championshipscore.platform.bukkit.minehunt.MineHuntMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;
import ink.ziip.championshipscore.worker.presentation.WorkerSidebar;
import ink.ziip.championshipscore.worker.presentation.WorkerTheme;
import ink.ziip.championshipscore.worker.routing.WorkerRespawnFallback;
import ink.ziip.championshipscore.worker.runtime.WorkerGameRuntime;
import ink.ziip.championshipscore.worker.session.WorkerMatchClock;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerSessionAudience;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/** Adapter between the shared survival match and the worker's durable roster and event stream. */
public final class MineHuntWorkerRuntime implements WorkerGameRuntime, MineHuntMatch.Host {
    private final WorldMatchPresentation presentation;
    private final SpectatorControlsPresentation controls;
    private final WorkerSidebar sidebar;

    private WorkerMatchSession session;
    private volatile MineHuntMatch match;

    private volatile WorkerRespawnFallback returns;
    private final MineHuntManifestPayload payload;

    public MineHuntWorkerRuntime(MatchManifest manifest) {
        payload = (MineHuntManifestPayload) manifest.payload();
        presentation = new WorldMatchPresentation(payload.messages());
        controls = SpectatorControlsPresentation.from(WorkerTheme.templates(presentation));
        sidebar =
                new WorkerSidebar(
                        manifest,
                        warning ->
                                java.util.logging.Logger.getLogger(getClass().getName())
                                        .warning(warning));
    }

    public WorldMatchPresentation presentation() {
        return presentation;
    }

    public SpectatorControlsPresentation controls() {
        return controls;
    }

    public boolean prepare(WorkerMatchSession host) {
        session = host;
        var manifest = host.manifest();
        String expected =
                UUID.nameUUIDFromBytes(
                                (payload.settings().toString() + manifest.worldBorder())
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .toString();
        return manifest.runMode() == MatchRunMode.DAILY && expected.equals(manifest.configHash());
    }

    public void start(WorkerMatchSession host) {
        if (!current()) return;
        var scheduler = new PlatformScheduler(host.plugin());
        returns =
                new WorkerRespawnFallback(
                        host,
                        scheduler,
                        id -> {
                            var active = match;
                            return active != null && active.alive(id);
                        },
                        player -> {
                            var active = match;
                            if (active != null) active.point(player, false);
                        });
        try {
            var game = new MineHuntMatch(host.plugin(), host.worlds().triad(), payload, this);
            match = game;
            game.prepare()
                    .toCompletableFuture()
                    .copy()
                    .orTimeout(90, TimeUnit.SECONDS)
                    .whenComplete(
                            (ok, error) -> {
                                if (!host.plugin().isEnabled()) return;
                                scheduler.runGlobal(
                                        () -> {
                                            if (match != game
                                                    || !current()
                                                    || host.state() != MatchState.COUNTDOWN) return;
                                            if (error != null) {
                                                fail(error);
                                                return;
                                            }
                                            try {
                                                host.round().beginRunning();
                                            } catch (RuntimeException ex) {
                                                fail(ex);
                                            }
                                        });
                            });
        } catch (RuntimeException failure) {
            fail(failure);
        }
    }

    private void fail(Throwable error) {
        session.plugin()
                .getLogger()
                .log(Level.WARNING, "MineHunt preparation failed for " + session.matchId(), error);
        session.round().abort("minehunt-preparation-failed");
    }

    public void running(WorkerMatchSession host) {
        match.start();
    }

    public void close() {
        var game = match;
        match = null;
        if (returns != null) returns.clear();
        if (game != null) game.close();
    }

    public boolean current() {
        return session != null && session.isCurrentRound();
    }

    public boolean participant(UUID id) {
        return current() && session.isPlaying(id);
    }

    public boolean audience(UUID id) {
        return current() && session.owns(id);
    }

    public void eliminated(UUID id) {
        if (current()) session.seats().eliminate(id);
    }

    @Override
    public Settlement decide(String reason) {
        var game = match;
        return game == null
                ? null
                : game.stopDecision()
                        .map(value -> new Settlement(value.attributes(), () -> result(value)))
                        .orElse(null);
    }

    @Override
    public Location placedSpawn(UUID id) {
        var game = match;
        return game == null ? null : game.placedSpawn(id);
    }

    public void settled(MineHuntSettlement result) {
        if (current())
            session.round().settle(new Settlement(result.attributes(), () -> result(result)));
    }

    public void broadcast(Component line) {
        if (!current()) return;
        session.audience()
                .forEachOnlineParticipant(
                        (player, role) -> {
                            if (session.owns(role.uuid())) player.sendMessage(line);
                        });
    }

    public void portalDeparture(Entity entity, Location from, World to) {
        var game = match;
        if (game == null || !current()) return;
        if (entity instanceof Player && from.getWorld() == session.worlds().triad().end())
            returns.endExit(entity.getUniqueId());
        game.departing(entity, from, to);
    }

    public boolean survivalRecovery() {
        return true;
    }

    public boolean closedRoster() {
        return true;
    }

    public void death(UUID id) {
        if (returns != null) returns.death(id);
    }

    @Override
    public void forget(UUID id) {
        if (returns != null) returns.forget(id);
    }

    public void ready(Player player, PlayerSnapshot role) {
        if (player.isDead() && session.state() == MatchState.RUNNING) death(role.uuid());
    }

    public void firstArrival(Player player) {
        player.setRespawnLocation(null);
    }

    public void forfeit(UUID id) {
        var game = match;
        if (game != null && current()) game.forfeit(id);
    }

    public boolean protectedPlayer(UUID id) {
        var game = match;
        return game == null || !game.alive(id) || game.frozen(id);
    }

    public Location spawn(UUID id) {
        var game = match;
        return game == null ? null : game.spawn(id);
    }

    public void show(Player player, PlayerSnapshot role) {
        sidebar.show(player);
    }

    public void hide(Player player) {
        sidebar.hide(player);
    }

    private Component line(String key, String fallback, String... substitutions) {
        if (presentation.messages().containsKey(key))
            return session.audience().message(key, substitutions);
        for (int i = 0; i < substitutions.length; i += 2)
            fallback = fallback.replace(substitutions[i], substitutions[i + 1]);
        return Component.text(fallback);
    }

    public void result(MineHuntSettlement result) {
        String winner =
                session.manifest().teams().stream()
                        .filter(
                                team ->
                                        team.members().stream()
                                                .anyMatch(
                                                        id -> {
                                                            return (result.winner()
                                                                                    == ink.ziip
                                                                                            .championshipscore
                                                                                            .minehunt
                                                                                            .rules
                                                                                            .MineHuntRole
                                                                                            .RUNNER
                                                                            ? payload.runners()
                                                                            : payload.hunters())
                                                                    .contains(id);
                                                        }))
                        .map(TeamSnapshot::name)
                        .findFirst()
                        .orElse(result.winner().name());
        var text = line("minehunt.winner", "Winner: %side%", "%side%", winner);
        var duration = Component.text(WorkerMatchClock.elapsedText(result.elapsedMillis() / 1000));

        session.audience()
                .forEachOnlineParticipant(
                        (player, role) ->
                                session.recovery()
                                        .waiting(
                                                player,
                                                role,
                                                () -> showResult(player, text, duration)));
    }

    private void showResult(Player player, Component text, Component duration) {
        sidebar.result(player, text, duration);
        player.sendMessage(text);
        WorkerSessionAudience.showTitle(player, text, duration, 5, 80, 10);
    }

    public void tick(WorkerMatchSession host, Component time) {
        var game = match;
        if (game == null || !current()) return;
        int freeze = game.freezeSeconds();
        var phase =
                freeze > 0
                        ? line(
                                "minehunt.sidebar.freeze",
                                "Head start: %time%s",
                                "%time%",
                                Integer.toString(freeze))
                        : line("minehunt.sidebar.running", "Hunt");
        var values =
                Map.of(
                        "{hunt.elapsed}",
                        time,
                        "{hunt.phase}",
                        phase,
                        "{hunt.runners}",
                        Component.text(game.runners()),
                        "{hunt.hunters}",
                        Component.text(game.hunters()));
        host.audience()
                .forEachOnlineParticipant(
                        (player, role) -> {
                            if (!current() || match != game) return;
                            returns.recover(player, role);
                            sidebar.render(
                                    player,
                                    role,
                                    host.state(),
                                    values,
                                    host.seats().sideline(role));
                        });
    }
}

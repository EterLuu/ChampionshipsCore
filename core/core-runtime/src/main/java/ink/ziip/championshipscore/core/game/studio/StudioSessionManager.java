package ink.ziip.championshipscore.core.game.studio;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.world.*;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.core.world.blueprint.MapArtifactBundle;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/** Main-thread draft ownership. The actor registry excludes editors from match admission. */
public final class StudioSessionManager extends BaseManager implements Listener {
    private final Map<UUID, StudioSession> sessions = new HashMap<>();

    private final Map<UUID, ArenaLease> opening = new HashMap<>();
    private final Map<UUID, ArenaLease> drafts = new HashMap<>();
    private final Map<UUID, CompletableFuture<MapArtifactBundle>> publishing = new HashMap<>();
    private final Executor main;

    public StudioSessionManager(RuntimePlugin plugin) {
        super(plugin);
        main = task -> plugin.getServer().getScheduler().runTask(plugin, task);
    }

    @Override
    public void load() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public Set<UUID> activeEditors() {
        return Set.copyOf(sessions.keySet());
    }

    public CompletableFuture<StudioSession> open(Player player, GameTypeEnum game, String map)
            throws IOException {
        UUID id = player.getUniqueId();
        var games = plugin.getGameManager();
        var manager = games.getAreaManager(game);
        if (!player.hasPermission(ChampionshipPermissions.ADMIN)
                || !player.isOnline()
                || opening.containsKey(id)
                || sessions.containsKey(id)
                || games.presence().isOccupied(id)
                || games.reservedOutsideMatch(id)
                || manager == null
                || manager.remoteExecutionConfigured()) throw new IOException("Unavailable editor");
        var target = manager.getSetupTarget(game, map);
        var worlds = plugin.getWorldManager();
        if (target == null
                || !WorldManager.isValidWorldName(target.worldName())
                || EphemeralWorldClone.reserved(target.worldName()))
            throw new IOException("Invalid source");
        String name = target.worldName();
        Path template = plugin.getFolder().resolve("maps").resolve(name);
        boolean published = Files.isDirectory(template, LinkOption.NOFOLLOW_LINKS);
        if (!published
                && (!target.canSaveMap()
                        || games.worldInUse(name)
                        || plugin.getPrepareSessionManager().usesWorld(name)))
            throw new IOException("Active source");
        var area = manager.getArea(map);
        var lease = area.acquireArenaWorlds();
        opening.put(id, lease);
        return lease.ready()
                .thenCompose(
                        ignored -> {
                            try {
                                if (opening.get(id) != lease
                                        || plugin.getServer().getPlayer(id) != player
                                        || area.isDisposed())
                                    throw new IOException("Expired request");
                                World source = plugin.getServer().getWorld(name);
                                if (source == null || worlds.isMainWorld(source))
                                    throw new IOException("Protected world");
                                if (!published) {
                                    if (!target.canSaveMap()
                                            || games.worldInUse(name)
                                            || plugin.getPrepareSessionManager().usesWorld(name))
                                        throw new IOException("Active source");
                                    source.save();
                                }
                                var environment = source.getEnvironment();
                                return worlds.clones()
                                        .draft(
                                                published
                                                        ? template
                                                        : source.getWorldFolder().toPath(),
                                                game.name(),
                                                map)
                                        .handleAsync(
                                                (draft, error) -> {
                                                    if (error != null)
                                                        throw new CompletionException(error);
                                                    try {
                                                        if (opening.get(id) != lease
                                                                || !player.isOnline()
                                                                || plugin.getServer().getPlayer(id)
                                                                        != player
                                                                || !player.hasPermission(
                                                                        ChampionshipPermissions
                                                                                .ADMIN)
                                                                || area.isDisposed()
                                                                || games.reservedOutsideMatch(id)
                                                                || manager.getArea(map) != area
                                                                || !target.worldName()
                                                                        .equals(name)) {
                                                            worlds.clones()
                                                                    .disposeEphemeralWorld(draft);
                                                            throw new IOException("Expired draft");
                                                        }
                                                        return enter(
                                                                player, target, draft, environment);
                                                    } catch (IOException failure) {
                                                        throw new CompletionException(failure);
                                                    }
                                                },
                                                main);
                            } catch (IOException failure) {
                                return CompletableFuture.failedFuture(failure);
                            }
                        })
                .whenComplete(
                        (session, error) -> {
                            opening.remove(id, lease);
                            lease.close();
                        });
    }

    private StudioSession enter(
            Player player,
            ink.ziip.championshipscore.core.game.setup.SetupTarget target,
            String draft,
            World.Environment environment)
            throws IOException {
        var id = player.getUniqueId();
        var worlds = plugin.getWorldManager();
        var games = plugin.getGameManager();
        var session =
                new StudioSession(
                        id,
                        new StudioWorldSandbox(target, draft, environment),
                        player.getGameMode());
        boolean success = false;
        try {
            if (!games.presence().enterEditor(id, session))
                throw new IOException("Occupied editor");
            sessions.put(id, session);
            World world = worlds.clones().mount(draft, environment);
            var lease = worlds.virtualization().acquire(Set.of(draft));
            drafts.put(id, lease);
            if (!lease.ready().isDone()
                    || lease.ready().isCompletedExceptionally()
                    || !player.teleport(world.getSpawnLocation()))
                throw new IOException("Cannot enter draft");
            player.setGameMode(GameMode.CREATIVE);
            success = true;
            return session;
        } finally {
            if (!success) {
                if (sessions.get(id) == session) close(id);
                else worlds.clones().disposeEphemeralWorld(draft);
            }
        }
    }

    public CompletableFuture<MapArtifactBundle> publish(UUID editor) throws IOException {
        StudioSession session = Objects.requireNonNull(sessions.get(editor));
        var sandbox = session.sandbox();
        World draft = plugin.getServer().getWorld(sandbox.worldName());
        if (draft == null) throw new IOException("Unavailable draft");
        draft.save();
        Path output = Files.createDirectories(plugin.getFolder().resolve("artifacts"));
        if (publishing.containsKey(editor)) throw new IOException("Already publishing");
        var target = output.resolve(sandbox.worldName() + "-" + UUID.randomUUID() + ".ccmap");
        var source = draft.getWorldFolder().toPath();
        var game = sandbox.gameType().name();
        var map = sandbox.name();
        var world = sandbox.source().worldName();
        var environment = sandbox.environment().name();
        var blueprints =
                plugin.getGameManager().getAreaManager(sandbox.gameType()).exportBlueprints();
        var publication =
                CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                return MapArtifactBundle.publish(
                                        target, source, game, map, world, environment, blueprints);
                            } catch (IOException failure) {
                                throw new UncheckedIOException(failure);
                            }
                        });
        publishing.put(editor, publication);
        return publication.whenCompleteAsync(
                (bundle, error) -> {
                    publishing.remove(editor, publication);
                    if (sessions.get(editor) == session
                            && (error == null || plugin.getServer().getPlayer(editor) == null)) {
                        try {
                            close(editor);
                        } catch (IOException failure) {
                            throw new UncheckedIOException(failure);
                        }
                    }
                },
                main);
    }

    public void abort(UUID editor) throws IOException {
        close(editor);
    }

    public void close(UUID editor) throws IOException {
        var pending = opening.remove(editor);
        if (pending != null) pending.close();
        if (publishing.containsKey(editor)) return;
        StudioSession session = sessions.get(editor);
        if (session == null) return;
        String name = session.sandbox().worldName();
        var worlds = plugin.getWorldManager();
        var lease = drafts.remove(editor);
        if (lease != null) lease.close();
        try {
            worlds.clones().disposeEphemeralWorld(name);
        } catch (IOException error) {
            if (plugin.getServer().getWorld(name) != null)
                drafts.put(editor, worlds.virtualization().acquire(Set.of(name)));
            throw error;
        }
        sessions.remove(editor);
        plugin.getGameManager().presence().exitEditor(editor, session);
        Player player = plugin.getServer().getPlayer(editor);
        if (player != null) player.setGameMode(session.originalMode());
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        var to = event.getTo();
        if (to == null
                || to.getWorld() == null
                || !to.getWorld().getName().toLowerCase(Locale.ROOT).startsWith("draft_")) return;
        var session = sessions.get(event.getPlayer().getUniqueId());
        if (session == null || !session.sandbox().worldName().equals(to.getWorld().getName()))
            event.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        var pending = opening.remove(id);
        if (pending != null) pending.close();
        StudioSession session = sessions.get(id);
        if (session == null) return;
        event.getPlayer().setGameMode(session.originalMode());
        // The disconnecting player may still be in the world's player list during this event.
        plugin.getServer()
                .getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (sessions.get(id) == session) cleanup(id);
                        });
    }

    private void cleanup(UUID editor) {
        try {
            close(editor);
        } catch (IOException | RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Draft retirement failed", failure);
        }
    }

    @Override
    public void unload() {
        HandlerList.unregisterAll(this);
        List.copyOf(opening.keySet()).forEach(this::cleanup);
        publishing.values().forEach(future -> future.handle((value, error) -> null).join());
        publishing.clear();
        activeEditors().forEach(this::cleanup);
    }
}

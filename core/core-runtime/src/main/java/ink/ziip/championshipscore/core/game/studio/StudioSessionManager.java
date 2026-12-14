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
import java.util.logging.Level;

/** Main-thread draft ownership. The actor registry excludes editors from match admission. */
public final class StudioSessionManager extends BaseManager implements Listener {
    private final Map<UUID, StudioSession> sessions = new HashMap<>();

    public StudioSessionManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public Set<UUID> activeEditors() {
        return Set.copyOf(sessions.keySet());
    }

    public StudioSession open(Player player, GameTypeEnum game, String map) throws IOException {
        UUID id = player.getUniqueId();
        var games = plugin.getGameManager();
        var manager = games.getAreaManager(game);
        if (!player.hasPermission(ChampionshipPermissions.ADMIN)
                || !player.isOnline()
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
        if (!manager.getArea(map).ensureArenaWorlds()) throw new IOException("Unavailable world");
        World source = plugin.getServer().getWorld(name);
        if (source == null || worlds.isMainWorld(source)) throw new IOException("Protected world");
        if (!published) {
            source.save();
            template = source.getWorldFolder().toPath();
        }
        String draft = worlds.clones().draft(template, game.name(), map);
        var session =
                new StudioSession(
                        id,
                        new StudioWorldSandbox(target, draft, source.getEnvironment()),
                        player.getGameMode());
        boolean success = false;
        try {
            if (!games.presence().enterEditor(id, session))
                throw new IOException("Occupied editor");
            sessions.put(id, session);
            World world = worlds.clones().mount(draft, source.getEnvironment());
            if (!worlds.virtualization().acquireArenaWorld(draft, id.toString())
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

    public MapArtifactBundle publish(UUID editor) throws IOException {
        StudioSession session = Objects.requireNonNull(sessions.get(editor));
        var sandbox = session.sandbox();
        World draft = plugin.getServer().getWorld(sandbox.worldName());
        if (draft == null) throw new IOException("Unavailable draft");
        draft.save();
        Path output = Files.createDirectories(plugin.getFolder().resolve("artifacts"));
        var bundle =
                MapArtifactBundle.publish(
                        output.resolve(sandbox.worldName() + "-" + UUID.randomUUID() + ".ccmap"),
                        draft.getWorldFolder().toPath(),
                        sandbox.gameType().name(),
                        sandbox.name(),
                        sandbox.source().worldName(),
                        sandbox.environment().name(),
                        plugin.getGameManager()
                                .getAreaManager(sandbox.gameType())
                                .exportBlueprints());
        close(editor);
        return bundle;
    }

    public void abort(UUID editor) throws IOException {
        close(editor);
    }

    public void close(UUID editor) throws IOException {
        StudioSession session = sessions.get(editor);
        if (session == null) return;
        String name = session.sandbox().worldName();
        var worlds = plugin.getWorldManager();
        worlds.virtualization().releaseArenaWorld(name, editor.toString());
        try {
            worlds.clones().disposeEphemeralWorld(name);
        } catch (IOException error) {
            if (plugin.getServer().getWorld(name) != null)
                worlds.virtualization().acquireArenaWorld(name, editor.toString());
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
        activeEditors().forEach(this::cleanup);
    }
}

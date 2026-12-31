package ink.ziip.championshipscore.platform.bukkit.player;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;

import io.papermc.paper.event.player.PlayerUntrackEntityEvent;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;

/** The wire boundary for managed spectators. Only owner threads consult Bukkit and role owners. */
public final class SpectatorProtocolGateway extends PacketListenerAbstract
        implements Listener, AutoCloseable {
    private static final double BLINK_DISTANCE_SQUARED = 9.0D;

    // Identity is the request token. A later teleport supersedes any pending snapshot.
    private static final class Reveal {
        final boolean blink;
        final Connection target;

        Reveal(Connection target, boolean blink) {
            this.target = target;
            this.blink = blink;
        }
    }

    private record Mode(boolean scope, boolean spectator) {
        boolean projected() {
            return scope && spectator;
        }
    }

    public record Identity(SpectatorRole role, SpectatorStyle style) {}

    private record Sample(
            UUID world,
            double x,
            double y,
            double z,
            double top,
            Set<Player> tracking,
            Component label) {}

    private record Peer(Connection target, int entity, SpectatorView mode, boolean visible) {}

    private static final class Connection {
        // A new connection must receive its own policy decision before any peer can be shown.
        final Set<Connection> allowed = ConcurrentHashMap.newKeySet();
        volatile Map<UUID, Peer> peers = Map.of();
        final SpectatorNames names = new SpectatorNames();
        volatile Sample sample;
        volatile SpectatorView preference = SpectatorView.DIM;
        String name;
        int labelId;
        int originalOrder;
        int appliedOrder;
        volatile Set<String> overlay = Set.of();

        final UUID id;
        final Player player;
        final com.github.retrooper.packetevents.protocol.player.User user;
        final Set<Integer> resync = ConcurrentHashMap.newKeySet();
        final Map<Integer, Reveal> reveals = new ConcurrentHashMap<>();
        volatile int entityId;
        volatile Mode mode = new Mode(false, false);
        volatile boolean menu;
        volatile int held;
        // One physical click may produce both use-on-block and use-item in the same tick.
        SpectatorControlAction lastAction;
        int actionTick;
        volatile SpectatorInput.Controls controls;

        Connection(Player player) {
            this.player = player;
            user = PacketEvents.getAPI().getPlayerManager().getUser(player);
            id = player.getUniqueId();
            entityId = player.getEntityId();
        }
    }

    private final Plugin plugin;
    private final PlatformScheduler scheduler;
    private final Predicate<UUID> gameSpectatorScope;
    private final Predicate<Inventory> readOnlyMenu;
    private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
    private final Map<Integer, Connection> entities = new ConcurrentHashMap<>();
    private final Map<UUID, Object> joining = new ConcurrentHashMap<>();
    // Serialize changes spanning both indexes, matrix rows and pending snapshots.
    // Never wait for a region or call packet/Bukkit code while holding this lock.
    private final Map<User, SpectatorTeams> teamViews = new ConcurrentHashMap<>();
    private volatile Function<UUID, Identity> identities;
    private io.papermc.paper.threadedregions.scheduler.ScheduledTask viewTask;
    private final Object lifecycle = new Object();
    private final VisibilityMatrix visibility = new VisibilityMatrix();
    private final Set<UUID> discreet = ConcurrentHashMap.newKeySet();
    private final Set<Connection> changed = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean queued = new AtomicBoolean();
    private volatile boolean closed;

    public SpectatorProtocolGateway(
            Plugin plugin, Predicate<UUID> gameSpectatorScope, Predicate<Inventory> readOnlyMenu) {
        super(PacketListenerPriority.HIGHEST);
        this.plugin = plugin;
        this.gameSpectatorScope = gameSpectatorScope;
        this.readOnlyMenu = readOnlyMenu;
        scheduler = new PlatformScheduler(plugin);
        PacketEvents.getAPI().getEventManager().registerListener(this);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (Player player : plugin.getServer().getOnlinePlayers())
            owned(
                    scheduler,
                    player,
                    () -> {
                        if (!closed && player.isOnline() && connection(player) == null)
                            connect(player);
                    });
    }

    /**
     * Called by the platform once its roster is available. All Bukkit sampling stays on the entity.
     */
    public void startViews(Function<UUID, Identity> identities) {
        this.identities = Objects.requireNonNull(identities);
        for (var viewer : connections.values())
            if (viewer.user != null)
                teamViews.computeIfAbsent(viewer.user, ignored -> new SpectatorTeams());
        viewTask =
                scheduler.runGlobalTimer(
                        () -> {
                            if (closed) return;
                            for (var connection : connections.values()) {
                                owned(scheduler, connection.player, () -> sample(connection));
                            }
                        },
                        1,
                        4);
    }

    private void sample(Connection c) {
        if (!current(c)) return;
        if (!c.player.isValid() || c.player.isDead()) {
            c.sample = null;
            if (!c.peers.isEmpty()) updatePeers(c);
            return;
        }
        var player = c.player;
        var identity = identities.apply(c.id);
        var role = identity.role();
        int order = role.order();
        if (order != c.appliedOrder) {
            if (c.appliedOrder == 0) c.originalOrder = player.getPlayerListOrder();
            player.setPlayerListOrder(order == 0 ? c.originalOrder : order);
            c.appliedOrder = order;
        }
        if (!c.mode.projected() || identity.style() == null) {
            c.sample = null;
            if (!c.peers.isEmpty()) updatePeers(c);
            return;
        }
        c.name = player.getName();
        if (c.labelId == 0) c.labelId = Bukkit.getUnsafe().nextEntityId(player.getWorld());
        var at = player.getLocation();
        var tracking = Collections.newSetFromMap(new IdentityHashMap<Player, Boolean>());
        tracking.addAll(player.getTrackedBy());
        c.preference = SpectatorView.read(player);
        var label = identity.style().name(role.watching() ? role : SpectatorRole.WAITING, c.name);
        c.sample =
                new Sample(
                        player.getWorld().getUID(),
                        at.getX(),
                        at.getY(),
                        at.getZ(),
                        at.getY() + player.getHeight() + 0.3,
                        tracking,
                        label);
        updatePeers(c);
    }

    public void refreshView(Player viewer) {
        var c = connection(viewer);
        if (c != null && identities != null) sample(c);
    }

    private void updatePeers(Connection viewer) {
        if (!current(viewer)) return;
        var from = viewer.sample;
        var next = new HashMap<UUID, Peer>();
        var members = new HashSet<String>();
        var labels = new HashMap<Integer, SpectatorNames.Label>();
        if (viewer.mode.projected()) {
            for (var target : connections.values()) {
                if (viewer == target
                        || !target.mode.projected()
                        || !viewer.allowed.contains(target)) continue;
                var at = target.sample;
                var detail = SpectatorView.Detail.NONE;
                if (from != null
                        && at != null
                        && from.world.equals(at.world)
                        && at.tracking.contains(viewer.player)) {
                    double dx = from.x - at.x, dy = from.y - at.y, dz = from.z - at.z;
                    detail = viewer.preference.detail(dx * dx + dy * dy + dz * dz);
                }
                boolean visible = detail != SpectatorView.Detail.NONE;
                next.put(target.id, new Peer(target, target.entityId, viewer.preference, visible));
                if (!visible) continue;
                members.add(target.name);
                if (detail == SpectatorView.Detail.LABEL
                        && !viewer.reveals.containsKey(target.entityId))
                    labels.put(
                            target.labelId,
                            new SpectatorNames.Label(new Vector3d(at.x, at.top, at.z), at.label));
            }
        }
        if (!members.isEmpty()) members.add(viewer.name);
        overlay(viewer, members);
        for (var entry : viewer.peers.entrySet()) {
            var old = entry.getValue();
            if (!next.containsKey(entry.getKey())
                    && current(old.target)
                    && viewer.allowed.contains(old.target)) {
                boolean allow = !old.target.mode.scope() || viewer.mode.projected();
                syncPeer(viewer, old.target, allow, old.visible && allow);
            }
        }
        next.forEach(
                (id, peer) -> {
                    var previous = viewer.peers.get(id);
                    if (!peer.equals(previous) || viewer.resync.contains(peer.entity))
                        syncPeer(
                                viewer,
                                peer.target,
                                peer.visible,
                                peer.visible && (previous == null || previous.visible));
                });
        viewer.peers = Map.copyOf(next);
        if (current(viewer)) viewer.names.update(labels, p -> send(viewer.player, p));
    }

    private void overlay(Connection viewer, Set<String> names) {
        if (viewer.overlay.equals(names) || viewer.user == null) return;
        var snapshot = Set.copyOf(names);
        viewer.overlay = snapshot;
        var user = viewer.user;
        var teams = teamViews.get(user);
        if (teams == null) return;
        ChannelHelper.runInEventLoop(
                user.getChannel(),
                () -> {
                    if (snapshot.isEmpty() || current(viewer) && viewer.overlay == snapshot)
                        teams.show(snapshot, user::sendPacketSilently);
                });
    }

    private void syncPeer(Connection viewer, Connection target, boolean show, boolean replace) {
        if (replace && !visibility.hidden(viewer.id, target.entityId))
            applyVisibility(viewer, target, false);
        applyVisibility(viewer, target, show);
    }

    private boolean dim(UUID viewer, Connection target) {
        var source = connections.get(viewer);
        return source != null
                && source != target
                && target != null
                && source.mode.projected()
                && target.mode.projected()
                && source.preference == SpectatorView.DIM;
    }

    public static GameMode clientMode(GameMode mode, boolean scope) {
        return scope && SpectatorStateService.isSpectatorPacket(mode) ? GameMode.ADVENTURE : mode;
    }

    static float clientMode(float value, boolean scope) {
        return scope && value == 3F ? 2F : value;
    }

    public static WrapperPlayServerPlayerInfoUpdate.PlayerInfo presentedInfo(
            WrapperPlayServerPlayerInfoUpdate.PlayerInfo source, boolean online, boolean scope) {
        var copy = new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(source);
        copy.setGameMode(clientMode(copy.getGameMode(), scope));
        if (online) copy.setListed(true);
        return copy;
    }

    public static byte clientFlags(byte flags, boolean targetSpectator, boolean viewerSpectator) {
        return targetSpectator || viewerSpectator ? (byte) (flags & ~0x20) : flags;
    }

    static byte ghostFlags(byte flags) {
        return (byte) ((flags | 0x20) & ~0x40);
    }

    private boolean inScope(UUID id) {
        var connection = connections.get(id);
        return connection == null ? joining.containsKey(id) : connection.mode.scope();
    }

    public boolean isProjectedSpectator(UUID id) {
        var connection = connections.get(id);
        return connection != null && connection.mode.projected();
    }

    public boolean nativeSpectator(UUID id) {
        var connection = connections.get(id);
        return connection != null && connection.mode.spectator();
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (closed || !(event.getPacketType() instanceof Server type)) return;
        UUID viewer = event.getUser().getUUID();
        if (viewer == null) return;
        switch (type) {
            case TEAMS -> {
                if (identities != null && !event.isCancelled()) {
                    var user = event.getUser();
                    if (!teamViews
                            .computeIfAbsent(user, ignored -> new SpectatorTeams())
                            .observe(new WrapperPlayServerTeams(event), user::sendPacketSilently))
                        event.setCancelled(true);
                }
            }
            case HURT_ANIMATION, DAMAGE_EVENT -> {
                int id =
                        type == Server.HURT_ANIMATION
                                ? new WrapperPlayServerHurtAnimation(event).getEntityId()
                                : new WrapperPlayServerDamageEvent(event).getEntityId();
                if (blocked(viewer, connections.get(viewer), id) || dim(viewer, entities.get(id)))
                    event.setCancelled(true);
            }
            case PLAYER_INFO_UPDATE -> {
                var packet = new WrapperPlayServerPlayerInfoUpdate(event);
                packet.setEntries(
                        packet.getEntries().stream()
                                .map(
                                        entry ->
                                                presentedInfo(
                                                        entry,
                                                        connections.containsKey(
                                                                entry.getProfileId()),
                                                        inScope(entry.getProfileId())))
                                .toList());
            }
            case CHANGE_GAME_STATE -> {
                var packet = new WrapperPlayServerChangeGameState(event);
                if (packet.getReason() == WrapperPlayServerChangeGameState.Reason.CHANGE_GAME_MODE)
                    packet.setValue(clientMode(packet.getValue(), inScope(viewer)));
            }
            case JOIN_GAME -> {
                var packet = new WrapperPlayServerJoinGame(event);
                boolean scope = inScope(viewer);
                packet.setGameMode(clientMode(packet.getGameMode(), scope));
                packet.setPreviousGameMode(clientMode(packet.getPreviousGameMode(), scope));
            }
            case RESPAWN -> {
                var packet = new WrapperPlayServerRespawn(event);
                boolean scope = inScope(viewer);
                packet.setGameMode(clientMode(packet.getGameMode(), scope));
                packet.setPreviousGameMode(clientMode(packet.getPreviousGameMode(), scope));
            }
            case ENTITY_METADATA -> metadata(viewer, event);
            case ENTITY_EQUIPMENT -> equipment(viewer, event);
            case SOUND_EFFECT -> {
                // Native movement sounds carry coordinates but no entity, so the matrix cannot
                // match them to a hidden player.
                if (discreet(viewer)
                        && new WrapperPlayServerSoundEffect(event).getSoundCategory()
                                == SoundCategory.PLAYER) event.setCancelled(true);
            }
            default -> {
                var connection = connections.get(viewer);
                if ((visibility.filtering(viewer)
                                || connection != null && !connection.reveals.isEmpty())
                        && VisibilityMatrix.suppress(
                                type, event, id -> blocked(viewer, connection, id)))
                    event.setCancelled(true);
            }
        }
    }

    private boolean discreet(UUID viewer) {
        return discreet.contains(viewer) && !isProjectedSpectator(viewer);
    }

    private void equipment(UUID viewer, PacketSendEvent event) {
        var connection = connections.get(viewer);
        if (connection == null) return;
        boolean mask = discreet(viewer);
        if (!mask
                && !connection.mode.projected()
                && !visibility.filtering(viewer)
                && connection.reveals.isEmpty()) return;
        var packet = new WrapperPlayServerEntityEquipment(event);
        int id = packet.getEntityId();
        if (blocked(viewer, connection, id)) {
            event.setCancelled(true);
            return;
        }
        if (dim(viewer, entities.get(id))) {
            packet.setEquipment(
                    packet.getEquipment().stream()
                            .map(item -> new Equipment(item.getSlot(), ItemStack.EMPTY))
                            .toList());
            return;
        }
        if (!mask || id == connection.entityId || !entities.containsKey(id)) return;
        var items = packet.getEquipment();
        List<Equipment> masked = null;
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (item.getSlot() != EquipmentSlot.MAIN_HAND
                    && item.getSlot() != EquipmentSlot.OFF_HAND) continue;
            if (masked == null) masked = new ArrayList<>(items);
            masked.set(i, new Equipment(item.getSlot(), ItemStack.EMPTY));
        }
        if (masked != null) packet.setEquipment(masked);
    }

    private boolean blocked(UUID viewer, Connection connection, int id) {
        var pending = connection == null ? null : connection.reveals.get(id);
        if (pending != null && entities.get(id) != pending.target) {
            connection.reveals.remove(id, pending);
            pending = null;
        }
        return pending != null && pending.blink || visibility.hidden(viewer, id);
    }

    private void metadata(UUID viewer, PacketSendEvent event) {
        var packet = new WrapperPlayServerEntityMetadata(event);
        if (blocked(viewer, connections.get(viewer), packet.getEntityId())) {
            event.setCancelled(true);
            return;
        }
        var target = entities.get(packet.getEntityId());
        if (target == null) return;
        boolean watching = isProjectedSpectator(viewer);
        boolean watched = isProjectedSpectator(target.id);
        if (!watching && !watched) return;
        var data = packet.getEntityMetadata();
        if (dim(viewer, target)) {
            var copy = new ArrayList<>(data);
            for (int i = 0; i < data.size(); i++) {
                var field = data.get(i);
                if (field.getIndex() == 0 && field.getValue() instanceof Byte flags)
                    copy.set(i, new EntityData<>(0, EntityDataTypes.BYTE, ghostFlags(flags)));
                if (field.getType() == EntityDataTypes.PARTICLES)
                    copy.set(
                            i,
                            new EntityData<>(
                                    field.getIndex(), EntityDataTypes.PARTICLES, List.of()));
            }
            packet.setEntityMetadata(copy);
            return;
        }
        for (int index = 0; index < data.size(); index++) {
            var field = data.get(index);
            if (field.getIndex() == 0 && field.getValue() instanceof Byte flags) {
                var copy = new ArrayList<>(data);
                copy.set(
                        index,
                        new EntityData<>(
                                0, EntityDataTypes.BYTE, clientFlags(flags, watched, watching)));
                packet.setEntityMetadata(copy);
                return;
            }
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (closed || event.isCancelled()) return;
        UUID id = event.getUser().getUUID();
        if (id == null || !isProjectedSpectator(id)) return;
        var connection = connections.get(id);
        if (connection == null || event.getPlayer() != connection.player) return;
        var controls = connection.controls;
        var input = SpectatorInput.receive(event, connection.menu, connection.held, controls);
        if (input == null) return;
        event.setCancelled(true);
        if (!input.resync() && input.action() == null) return;
        try {
            scheduler.runEntity(
                    connection.player,
                    () -> {
                        if (!current(connection) || !isProjectedSpectator(id)) return;
                        if (input.resync()) connection.player.updateInventory();
                        if (input.action() != null
                                && controls != null
                                && controls == connection.controls
                                && !connection.menu
                                && (input.action().inventoryClick()
                                        || input.action().slot()
                                                == connection
                                                        .player
                                                        .getInventory()
                                                        .getHeldItemSlot())) {
                            int tick = connection.player.getTicksLived();
                            if (connection.actionTick == tick
                                    && input.action().equals(connection.lastAction)) return;
                            connection.actionTick = tick;
                            connection.lastAction = input.action();
                            controls.handler().accept(input.action());
                        }
                    });
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            if (!closed) throw stopped;
        }
    }

    public void bindControls(
            Player player, Set<Integer> slots, Consumer<SpectatorControlAction> handler) {
        var connection = connection(player);
        if (connection == null) return;
        connection.held = player.getInventory().getHeldItemSlot();
        connection.controls = new SpectatorInput.Controls(slots, handler);
        refreshSpectatorScope(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        var connection = connection(event.getPlayer());
        if (connection != null) connection.held = event.getNewSlot();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) {
            var connection = connection(player);
            if (connection != null) connection.menu = readOnlyMenu.test(event.getInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            var connection = connection(player);
            if (connection != null) connection.menu = false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED
                && gameSpectatorScope.test(event.getUniqueId())) {
            UUID id = event.getUniqueId();
            Object login = new Object();
            joining.put(id, login);
            scheduler.runGlobalLater(() -> joining.remove(id, login), 1200);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        connect(event.getPlayer());
    }

    private void connect(Player player) {
        var connection = new Connection(player);
        connection.menu = readOnlyMenu.test(player.getOpenInventory().getTopInventory());
        boolean spectator = gameSpectatorScope.test(connection.id);
        synchronized (lifecycle) {
            if (closed) return;
            var previous = connections.get(connection.id);
            if (previous != null && previous.player == player) return;
            if (previous != null) retire(previous);
            var recycled = entities.get(connection.entityId);
            if (recycled != null) retire(recycled);
            // Seed privacy before the first tracking packet. On Folia the complete
            // policy pass runs later, on each viewer's own entity scheduler.
            for (var other : connections.values()) {
                if (spectator && (identities != null || !other.mode.scope()))
                    visibility.change(other.id, connection.entityId, false);
                if ((!spectator || identities != null) && other.mode.scope())
                    visibility.change(connection.id, other.entityId, false);
            }
            if (identities != null && connection.user != null)
                teamViews.computeIfAbsent(connection.user, ignored -> new SpectatorTeams());
            connection.mode = new Mode(spectator, false);
            entities.put(connection.entityId, connection);
            connections.put(connection.id, connection);
        }
        refreshSpectatorScope(player);
        joining.remove(connection.id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        var connection = connection(event.getPlayer());
        if (connection != null) retire(connection);
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        var user = event.getUser();
        teamViews.remove(user);
        UUID id = user.getUUID();
        if (closed || id == null) return;
        var leaving = connections.get(id);
        if (leaving == null || leaving.user != user) return;
        // A channel can close before the region runs its quit listeners. Give Bukkit
        // the first chance to finish, and never retire a replacement by UUID alone.
        try {
            scheduler.runGlobalLater(() -> retire(leaving), 1L);
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            retire(leaving);
        }
    }

    private void retire(Connection connection) {
        synchronized (lifecycle) {
            if (!connections.remove(connection.id, connection)) return;
            entities.remove(connection.entityId, connection);
            visibility.disconnect(connection.id, connection.entityId);
            discreet.remove(connection.id);
            changed.remove(connection);
            for (var other : connections.values()) other.allowed.remove(connection);
            connection.allowed.clear();
            connection.controls = null;
            invalidateReveals(connection);
        }
    }

    private void invalidateReveals(Connection connection) {
        connection.reveals.clear();
        connection.resync.clear();
        for (var other : connections.values()) {
            other.reveals.remove(connection.entityId);
            other.resync.remove(connection.entityId);
        }
    }

    private Connection connection(Player player) {
        var current = connections.get(player.getUniqueId());
        return current != null && current.player == player ? current : null;
    }

    private boolean current(Connection connection) {
        return !closed && connections.get(connection.id) == connection;
    }

    public void refreshSpectatorScope(Player player) {
        var connection = connection(player);
        if (connection != null) updateMode(connection, player.getGameMode());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onModeChange(PlayerGameModeChangeEvent event) {
        var connection = connection(event.getPlayer());
        if (connection != null) updateMode(connection, event.getNewGameMode());
    }

    private void updateMode(Connection connection, org.bukkit.GameMode mode) {
        boolean previous = connection.mode.projected();
        connection.mode =
                new Mode(
                        gameSpectatorScope.test(connection.id),
                        SpectatorStateService.isSpectatorMode(mode));
        boolean projected = connection.mode.projected();
        if (!projected) connection.controls = null;
        if (previous == projected) return;
        connection.sample = null;
        if (identities != null) {
            updatePeers(connection);
            // Drop old overlays on the viewer region even when the target changed regions.
            for (var viewer : connections.values()) {
                if (viewer == connection || !viewer.mode.projected()) continue;
                owned(
                        scheduler,
                        viewer.player,
                        () -> {
                            if (current(viewer) && current(connection)) updatePeers(viewer);
                        });
            }
        }
        if (connection.mode.spectator())
            send(
                    connection.player,
                    new WrapperPlayServerChangeGameState(
                            WrapperPlayServerChangeGameState.Reason.CHANGE_GAME_MODE,
                            projected ? 2F : 3F));
        refresh(connection);
        if (discreet.contains(connection.id)) resendHands(connection, scheduler, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        var player = event.getPlayer();
        scheduler.runEntity(player, () -> recache(player));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        recache(event.getPlayer());
    }

    public void recache(Player player) {
        var connection = connection(player);
        if (connection == null) return;
        connection.sample = null;
        if (identities != null) {
            connection.names.update(Map.of(), p -> send(player, p));
            updatePeers(connection);
        }
        int next = player.getEntityId();
        synchronized (lifecycle) {
            if (!current(connection)) return;
            int previous = connection.entityId;
            if (previous != next) {
                invalidateReveals(connection);
                var recycled = entities.get(next);
                if (recycled != null) retire(recycled);
                entities.remove(previous, connection);
                connection.entityId = next;
                visibility.replace(previous, next);
                entities.put(next, connection);
            }
        }
        refreshSpectatorScope(player);
        if (isProjectedSpectator(connection.id)) refresh(connection);
    }

    /** Coalesce simultaneous role changes. Native metadata packets carry later potion changes. */
    private void refresh(Connection connection) {
        synchronized (lifecycle) {
            if (!current(connection)) return;
            changed.add(connection);
        }
        if (!plugin.isEnabled()) return;
        if (queued.compareAndSet(false, true)) scheduler.runGlobal(this::flush);
    }

    private void flush() {
        if (closed) return;
        var batch = new HashSet<Connection>();
        for (var connection : changed) if (changed.remove(connection)) batch.add(connection);
        queued.set(false);
        if (!changed.isEmpty() && queued.compareAndSet(false, true))
            scheduler.runGlobal(this::flush);
        publish(batch, scheduler, false);
    }

    private void publish(Set<Connection> batch, PlatformScheduler owner, boolean cleanup) {
        if (batch.isEmpty()) return;
        var online = List.copyOf(connections.values());
        for (var target : online) {
            boolean broadcast = batch.contains(target);
            owned(
                    owner,
                    target.player,
                    () -> {
                        if (!available(target, cleanup)) return;
                        byte flags = NativeEntityPackets.sharedFlags(target.player);
                        int entityId = target.entityId;
                        var mode = GameMode.valueOf(target.player.getGameMode().name());
                        if (cleanup
                                && target.mode.projected()
                                && SpectatorStateService.isSpectatorPacket(mode))
                            send(
                                    target.player,
                                    new WrapperPlayServerChangeGameState(
                                            WrapperPlayServerChangeGameState.Reason
                                                    .CHANGE_GAME_MODE,
                                            3F));
                        for (var viewer : broadcast ? online : batch) {
                            owned(
                                    owner,
                                    viewer.player,
                                    () -> {
                                        if (!available(viewer, cleanup)
                                                || (!cleanup && !current(target))
                                                || target.entityId != entityId) return;
                                        if (broadcast) sendMode(viewer.player, target.id, mode);
                                        if (cleanup || !visibility.hidden(viewer.id, entityId))
                                            sendFlags(viewer.player, entityId, flags);
                                    });
                        }
                    });
        }
    }

    private static void sendMode(Player viewer, UUID target, GameMode mode) {
        var entry = new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(target);
        entry.setGameMode(mode);
        send(
                viewer,
                new WrapperPlayServerPlayerInfoUpdate(
                        WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_GAME_MODE, entry));
    }

    private static void sendFlags(Player viewer, int entityId, byte flags) {
        send(
                viewer,
                new WrapperPlayServerEntityMetadata(
                        entityId, List.of(new EntityData<>(0, EntityDataTypes.BYTE, flags))));
    }

    /** A discreet viewer hears no native player sounds and sees other players empty-handed. */
    public void setDiscreet(UUID viewer, boolean enabled) {
        boolean changed = enabled && !closed ? discreet.add(viewer) : discreet.remove(viewer);
        var connection = connections.get(viewer);
        if (changed && connection != null && !connection.mode.projected())
            resendHands(connection, scheduler, false);
    }

    /** Equipment is only sent when it changes, so a new view must replace what is already shown. */
    private void resendHands(Connection viewer, PlatformScheduler owner, boolean cleanup) {
        for (var target : connections.values()) {
            if (target == viewer || visibility.hidden(viewer.id, target.entityId)) continue;
            owned(
                    owner,
                    target.player,
                    () -> {
                        if (!available(target, cleanup)) return;
                        int id = target.entityId;
                        var hands = PlayerTrackingSnapshot.hands(target.player, viewer.player);
                        if (hands.isEmpty()) return;
                        owned(
                                owner,
                                viewer.player,
                                () -> {
                                    if (available(viewer, cleanup)
                                            && (cleanup || current(target))
                                            && target.entityId == id
                                            && !visibility.hidden(viewer.id, id))
                                        send(
                                                viewer.player,
                                                new WrapperPlayServerEntityEquipment(id, hands));
                                });
                    });
        }
    }

    /** Diagnostics and locator bars must respect a hidden peer without changing gameplay policy. */
    public boolean hidden(UUID viewer, UUID target) {
        var connection = connections.get(target);
        return connection != null && visibility.hidden(viewer, connection.entityId);
    }

    /** Called by visibility policy owners on the viewer thread. */
    public void setVisible(UUID viewerId, UUID targetId, boolean visible) {
        var viewer = connections.get(viewerId);
        var target = connections.get(targetId);
        if (closed || viewer == null || target == null || viewer == target) return;
        if (identities != null) {
            synchronized (lifecycle) {
                if (!current(viewer) || !current(target)) return;
                if (visible) viewer.allowed.add(target);
                else viewer.allowed.remove(target);
            }
            if (!visible && viewer.peers.containsKey(targetId)) updatePeers(viewer);
            if (visible && viewer.mode.projected() && target.mode.projected()) {
                var peer = viewer.peers.get(targetId);
                visible = peer != null && peer.target == target && peer.visible;
            }
        }
        applyVisibility(viewer, target, visible);
    }

    private void applyVisibility(Connection viewer, Connection target, boolean visible) {
        UUID viewerId = viewer.id;
        int id;
        synchronized (lifecycle) {
            if (!current(viewer) || !current(target)) return;
            id = target.entityId;
            boolean retry = viewer.resync.remove(id);
            if (!visibility.change(viewerId, id, visible) && !retry) return;
            if (!visible) viewer.reveals.remove(id);
        }
        if (visible) reveal(viewer, target, scheduler, false);
        else if (current(viewer) && entities.get(id) == target) {
            try {
                send(viewer.player, new WrapperPlayServerDestroyEntities(id));
            } catch (RuntimeException failure) {
                synchronized (lifecycle) {
                    if (current(viewer)
                            && entities.get(id) == target
                            && visibility.hidden(viewer.id, id)) viewer.resync.add(id);
                }
                logFailure(failure);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUntrack(PlayerUntrackEntityEvent event) {
        var viewer = connection(event.getPlayer());
        if (viewer != null && event.getEntity() instanceof Player target)
            viewer.reveals.computeIfPresent(
                    target.getEntityId(),
                    (id, reveal) -> reveal.target.player == target ? null : reveal);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        beginBlink(event.getPlayer(), event.getFrom(), event.getTo()).run();
    }

    public interface AsyncTeleportHost {
        SpectatorProtocolGateway playerPackets();
    }

    /** Folia can place a player asynchronously without firing PlayerTeleportEvent. */
    public static CompletableFuture<Boolean> teleportAsync(
            Plugin plugin, Player player, Location to) {
        var gateway = plugin instanceof AsyncTeleportHost host ? host.playerPackets() : null;
        if (gateway == null) return player.teleportAsync(to);
        Runnable finish = gateway.beginBlink(player, player.getLocation(), to);
        try {
            var result = player.teleportAsync(to);
            result.whenComplete((ok, error) -> finish.run());
            return result;
        } catch (RuntimeException failure) {
            finish.run();
            throw failure;
        }
    }

    private static final Runnable NO_BLINK = () -> {};

    private Runnable beginBlink(Player player, Location from, Location to) {
        if (closed
                || to == null
                || from.getWorld() == null
                || !from.getWorld().equals(to.getWorld())
                || from.distanceSquared(to) < BLINK_DISTANCE_SQUARED) return NO_BLINK;
        var target = connection(player);
        if (target == null) return NO_BLINK;
        int id = target.entityId;
        var request = new Reveal(target, true);
        var viewers = new ArrayList<Connection>();
        for (Player tracked : target.player.getTrackedBy()) {
            var viewer = connection(tracked);
            if (viewer == null || viewer == target) continue;
            Reveal previous;
            synchronized (lifecycle) {
                if (!current(viewer)
                        || !current(target)
                        || target.entityId != id
                        || visibility.hidden(viewer.id, id)) continue;
                previous = viewer.reveals.put(id, request);
            }
            viewers.add(viewer);
            if (previous != null && previous.blink) continue;
            try {
                owned(
                        scheduler,
                        viewer.player,
                        () -> {
                            var pending = viewer.reveals.get(id);
                            if (pending != null
                                    && pending.blink
                                    && current(viewer)
                                    && current(target)
                                    && target.entityId == id
                                    && !visibility.hidden(viewer.id, id))
                                send(viewer.player, new WrapperPlayServerDestroyEntities(id));
                        });
            } catch (RuntimeException failure) {
                logFailure(failure);
            }
        }
        if (viewers.isEmpty()) return NO_BLINK;
        return () -> finishBlink(target, id, request, viewers);
    }

    private void finishBlink(Connection target, int id, Reveal request, List<Connection> viewers) {
        if (!current(target) || target.entityId != id) {
            viewers.forEach(viewer -> viewer.reveals.remove(id, request));
            return;
        }
        // EntityScheduler.execute always waits one tick, including on the owning region.
        Runnable retired = () -> viewers.forEach(viewer -> failedReveal(viewer, id, request));
        boolean scheduled = false;
        try {
            scheduled =
                    scheduler.runEntity(
                            target.player,
                            () -> {
                                for (var viewer : viewers)
                                    captureReveal(viewer, target, id, request, scheduler, false);
                            },
                            retired);
        } finally {
            if (!scheduled) retired.run();
        }
    }

    private void reveal(
            Connection viewer, Connection target, PlatformScheduler owner, boolean cleanup) {
        int id = target.entityId;
        var request = new Reveal(target, false);
        synchronized (lifecycle) {
            if (!cleanup
                    && (!current(viewer)
                            || !current(target)
                            || target.entityId != id
                            || visibility.hidden(viewer.id, id))) return;
            if (viewer.reveals.putIfAbsent(id, request) != null) return;
        }
        try {
            owned(
                    owner,
                    target.player,
                    () -> captureReveal(viewer, target, id, request, owner, cleanup),
                    () -> failedReveal(viewer, id, request));
        } catch (RuntimeException failure) {
            failedReveal(viewer, id, request);
            logFailure(failure);
        }
    }

    private void logFailure(RuntimeException failure) {
        if (!closed && plugin.getLogger() != null)
            plugin.getLogger().log(Level.WARNING, "Player tracking update failed", failure);
    }

    private void failedReveal(Connection viewer, int id, Reveal request) {
        synchronized (lifecycle) {
            if (viewer.reveals.remove(id, request)
                    && current(viewer)
                    && entities.get(id) == request.target
                    && !visibility.hidden(viewer.id, id)) viewer.resync.add(id);
        }
    }

    private void captureReveal(
            Connection viewer,
            Connection target,
            int id,
            Reveal request,
            PlatformScheduler owner,
            boolean cleanup) {
        if (viewer.reveals.get(id) != request) return;
        Runnable discard = () -> failedReveal(viewer, id, request);
        try {
            if (!available(target, cleanup)
                    || target.entityId != id
                    || !cleanup && (!current(viewer) || visibility.hidden(viewer.id, id))) {
                discard.run();
                return;
            }
            var snapshot = PlayerTrackingSnapshot.capture(target.player, viewer.player);
            if (snapshot == null || snapshot.entityId() != id) {
                discard.run();
                return;
            }
            owned(
                    owner,
                    viewer.player,
                    () -> {
                        if (viewer.reveals.get(id) != request) return;
                        try {
                            if (!available(viewer, cleanup)
                                    || !cleanup
                                            && (!current(target)
                                                    || visibility.hidden(viewer.id, id))
                                    || target.entityId != id
                                    || !viewer.player
                                            .getWorld()
                                            .getUID()
                                            .equals(snapshot.world())) {
                                discard.run();
                                return;
                            }
                            // Remove the blink filter before sending our own spawn packets.
                            if (!viewer.reveals.remove(id, request)) return;
                            for (var packet : snapshot.packets()) send(viewer.player, packet);
                        } catch (RuntimeException failure) {
                            synchronized (lifecycle) {
                                viewer.reveals.remove(id, request);
                                if (current(viewer)
                                        && entities.get(id) == target
                                        && !visibility.hidden(viewer.id, id)) viewer.resync.add(id);
                            }
                            logFailure(failure);
                        }
                    },
                    discard);
        } catch (RuntimeException failure) {
            discard.run();
            logFailure(failure);
        }
    }

    private boolean available(Connection connection, boolean cleanup) {
        if (!cleanup) return current(connection);
        var installed = plugin.getServer().getPluginManager().getPlugin(plugin.getName());
        return (installed == null || installed == plugin)
                && connection.player.isOnline()
                && Bukkit.getPlayer(connection.id) == connection.player;
    }

    private static void send(Player player, PacketWrapper<?> packet) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    private void owned(PlatformScheduler owner, Player player, Runnable work) {
        owned(owner, player, work, () -> {});
    }

    private void owned(PlatformScheduler owner, Player player, Runnable work, Runnable retired) {
        if (Bukkit.isOwnedByCurrentRegion(player)) work.run();
        else
            owner.supplyEntity(
                            player,
                            () -> {
                                work.run();
                                return true;
                            })
                    .thenAccept(
                            done -> {
                                if (done == null) retired.run();
                            })
                    .exceptionally(
                            failure -> {
                                retired.run();
                                if (!closed)
                                    plugin.getLogger()
                                            .log(
                                                    Level.WARNING,
                                                    "Player packet scheduling failed",
                                                    failure);
                                return null;
                            });
    }

    public void forEachViewer(java.util.function.BiConsumer<Player, Set<UUID>> work) {
        var ids = Set.copyOf(connections.keySet());
        for (var viewer : connections.values())
            owned(
                    scheduler,
                    viewer.player,
                    () -> {
                        if (current(viewer)) work.accept(viewer.player, ids);
                    });
    }

    public void restoreVisibility() {
        for (var id : Set.copyOf(discreet)) setDiscreet(id, false);
        for (var viewer : connections.values())
            owned(
                    scheduler,
                    viewer.player,
                    () -> {
                        if (!current(viewer)) return;
                        for (int entity : visibility.targets(viewer.id)) {
                            var target = entities.get(entity);
                            if (target != null) setVisible(viewer.id, target.id, true);
                        }
                    });
    }

    public void close(PlatformScheduler cleanup) {
        synchronized (lifecycle) {
            if (closed) return;
            closed = true;
        }
        if (viewTask != null) viewTask.cancel();
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        HandlerList.unregisterAll(this);
        // A role may have been released during disable, after the last scheduled flush.
        var restore = new HashSet<>(changed);
        for (var connection : connections.values())
            if (connection.mode.projected()) restore.add(connection);
        publish(restore, cleanup, true);
        for (var viewer : connections.values()) {
            if (identities != null) {
                // Always queue a final removal, including while a sample is being published.
                var teams = viewer.user == null ? null : teamViews.get(viewer.user);
                if (teams != null)
                    ChannelHelper.runInEventLoop(
                            viewer.user.getChannel(),
                            () -> teams.show(Set.of(), viewer.user::sendPacketSilently));
                owned(
                        cleanup,
                        viewer.player,
                        () -> {
                            if (!available(viewer, true)) return;
                            viewer.names.update(Map.of(), p -> send(viewer.player, p));
                            if (viewer.appliedOrder != 0)
                                viewer.player.setPlayerListOrder(viewer.originalOrder);
                        });
            }
            if (discreet(viewer.id)) resendHands(viewer, cleanup, true);
            var restoreIds = new HashSet<>(visibility.targets(viewer.id));
            for (var peer : viewer.peers.values())
                if (peer.visible && entities.get(peer.entity) == peer.target)
                    restoreIds.add(peer.entity);
            restoreIds.addAll(viewer.reveals.keySet());
            restoreIds.addAll(viewer.resync);
            viewer.reveals.clear();
            for (int id : restoreIds) {
                var target = entities.get(id);
                if (target != null) reveal(viewer, target, cleanup, true);
            }
        }
        changed.clear();
        teamViews.clear();
        connections.clear();
        entities.clear();
        joining.clear();
        discreet.clear();
    }

    @Override
    public void close() {
        close(scheduler);
    }
}

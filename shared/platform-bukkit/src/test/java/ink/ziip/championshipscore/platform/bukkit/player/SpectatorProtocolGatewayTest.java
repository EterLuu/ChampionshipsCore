package ink.ziip.championshipscore.platform.bukkit.player;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.github.retrooper.packetevents.*;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.*;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.data.*;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.*;
import com.github.retrooper.packetevents.protocol.player.*;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.protocol.sound.Sounds;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.dimension.DimensionTypeRef;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.*;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.*;

import net.kyori.adventure.text.Component;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.*;

import java.util.*;

class SpectatorProtocolGatewayTest {
    @Test
    void onlyExplicitGameSpectatorModeIsRewrittenForClients() {
        for (GameMode mode : GameMode.values()) {
            assertEquals(
                    mode == GameMode.SPECTATOR ? GameMode.ADVENTURE : mode,
                    SpectatorProtocolGateway.clientMode(mode, true));
            assertEquals(mode, SpectatorProtocolGateway.clientMode(mode, false));
        }
        assertNull(SpectatorProtocolGateway.clientMode(null, true));
        assertNull(SpectatorProtocolGateway.clientMode(null, false));
    }

    @Test
    void onlineHiddenSpectatorKeepsItsCompleteTabIdentityAndStatus() {
        var original =
                new PlayerInfo(
                        new UserProfile(UUID.randomUUID(), "Spectator"),
                        false,
                        137,
                        GameMode.SPECTATOR,
                        Component.text("custom display"),
                        new com.github.retrooper.packetevents.protocol.chat.RemoteChatSession(
                                UUID.randomUUID(),
                                new PublicProfileKey(java.time.Instant.MAX, null, new byte[] {7})),
                        23,
                        false);
        var result = SpectatorProtocolGateway.presentedInfo(original, true, true);
        assertTrue(result.isListed());
        assertEquals(GameMode.ADVENTURE, result.getGameMode());
        assertEquals(original.getGameProfile(), result.getGameProfile());
        assertEquals(original.getLatency(), result.getLatency());
        assertEquals(original.getDisplayName(), result.getDisplayName());
        assertEquals(original.getChatSession(), result.getChatSession());
        assertEquals(23, result.getListOrder());
        assertFalse(result.isShowHat());
        assertFalse(original.isListed());
        assertEquals(GameMode.SPECTATOR, original.getGameMode());
        var nativeSpectator = SpectatorProtocolGateway.presentedInfo(original, true, false);
        assertTrue(nativeSpectator.isListed());
        assertEquals(GameMode.SPECTATOR, nativeSpectator.getGameMode());
        assertEquals(result.getGameProfile(), nativeSpectator.getGameProfile());
        assertEquals(result.getListOrder(), nativeSpectator.getListOrder());
    }

    @Test
    void spectatorsSeeInvisiblePlayersAndOtherFlagsRemainUnchanged() {
        for (int value = 0; value < 256; value++) {
            byte flags = (byte) value;
            assertEquals(flags, SpectatorProtocolGateway.clientFlags(flags, false, false));
            assertEquals(
                    (byte) (value & ~0x20),
                    SpectatorProtocolGateway.clientFlags(flags, false, true));
            assertEquals(
                    (byte) (value & ~0x20),
                    SpectatorProtocolGateway.clientFlags(flags, true, false));
        }
    }

    @Test
    void normalPlayerModesAndOfflineSyntheticTabEntriesRemainIntact() {
        var original =
                new PlayerInfo(
                        new UserProfile(UUID.randomUUID(), "Player"),
                        false,
                        4,
                        GameMode.SURVIVAL,
                        null,
                        null);
        assertEquals(
                GameMode.SURVIVAL,
                SpectatorProtocolGateway.presentedInfo(original, true, true).getGameMode());
        assertTrue(SpectatorProtocolGateway.presentedInfo(original, true, true).isListed());
        assertFalse(SpectatorProtocolGateway.presentedInfo(original, false, false).isListed());
    }

    private static final class Api extends PacketEventsAPI<Object> {
        Player broken;
        final Map<UUID, User> users = new HashMap<>();
        final List<Object> packets = new ArrayList<>();

        @Override
        public PlayerManager getPlayerManager() {
            return proxy(
                    PlayerManager.class,
                    (self, method, args) -> {
                        if (method.getName().equals("getUser"))
                            return users.get(((Player) args[0]).getUniqueId());
                        if (args[0] == broken) throw new IllegalStateException("viewer");
                        packets.add(args[1]);
                        return null;
                    });
        }

        @Override
        public ServerManager getServerManager() {
            return () -> ServerVersion.V_26_3;
        }

        @Override
        public boolean isLoaded() {
            return true;
        }

        @Override
        public boolean isInitialized() {
            return true;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public void init() {}

        @Override
        public Object getPlugin() {
            return this;
        }

        @Override
        public ProtocolManager getProtocolManager() {
            return null;
        }

        @Override
        public NettyManager getNettyManager() {
            return new io.github.retrooper.packetevents.impl.netty.NettyManagerImpl();
        }

        @Override
        public ChannelInjector getInjector() {
            return null;
        }
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(
                java.lang.reflect.Proxy.newProxyInstance(
                        type.getClassLoader(), new Class[] {type}, handler));
    }

    private static final class Sent extends PacketSendEvent {
        Sent(Server type, User viewer, PacketWrapper<?> packet) {
            super(0, type, ServerVersion.V_26_3, null, viewer, null, null);
            setLastUsedWrapper(packet);
        }
    }

    private static final class Received extends PacketReceiveEvent {
        Received(Client type, User viewer, Player player, PacketWrapper<?> packet) {
            super(0, type, ServerVersion.V_26_3, null, viewer, player, null);
            setLastUsedWrapper(packet);
        }
    }

    private final List<Runnable> tasks = new ArrayList<>();
    private int resyncs;
    private final UUID viewerId = UUID.randomUUID();
    private final UUID targetId = UUID.randomUUID();
    private final Api api = new Api();
    private final PacketEventsAPI<?> previous = PacketEvents.getAPI();
    private User viewer;
    private Player player;
    private Player target;
    private final java.util.concurrent.CompletableFuture<Boolean> placement =
            new java.util.concurrent.CompletableFuture<>();
    private final UUID worldId = UUID.randomUUID();
    private final World world =
            proxy(
                    World.class,
                    (self, method, args) ->
                            switch (method.getName()) {
                                case "getUID" -> worldId;
                                case "equals" -> self == args[0];
                                default -> null;
                            });
    private SpectatorProtocolGateway gateway;
    private final List<SpectatorControlAction> dispatched = new ArrayList<>();

    private Player player(UUID id, int entity, org.bukkit.GameMode mode) {
        var scheduler =
                proxy(
                        io.papermc.paper.threadedregions.scheduler.EntityScheduler.class,
                        (self, method, args) -> {
                            tasks.add((Runnable) args[1]);
                            return true;
                        });
        var inventory =
                proxy(org.bukkit.inventory.PlayerInventory.class, (self, method, args) -> 2);
        var view = proxy(org.bukkit.inventory.InventoryView.class, (self, method, args) -> null);
        return proxy(
                Player.class,
                (self, method, args) ->
                        switch (method.getName()) {
                            case "getUniqueId" -> id;
                            case "equals" -> self == args[0];
                            case "hashCode" -> System.identityHashCode(self);
                            case "getEntityId" -> entity;
                            case "getWorld" -> world;
                            case "getLocation" -> new Location(world, 0, 64, 0);
                            case "teleportAsync" -> placement;
                            case "getTrackedBy" ->
                                    tracking != null
                                            ? tracking
                                            : Collections.singleton(
                                                    id.equals(targetId) ? player : target);
                            case "getTicksLived" -> 30;
                            case "getGameMode" -> mode;
                            case "getScheduler" -> scheduler;
                            case "getInventory" -> inventory;
                            case "getOpenInventory" -> view;
                            case "updateInventory" -> {
                                resyncs++;
                                yield null;
                            }
                            default -> null;
                        });
    }

    @BeforeEach
    void start() {
        PacketEvents.setAPI(api);
        var manager = proxy(org.bukkit.plugin.PluginManager.class, (self, method, args) -> null);
        var global = mock(io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler.class);
        doAnswer(
                        call -> {
                            java.util.function.Consumer<
                                            io.papermc.paper.threadedregions.scheduler
                                                    .ScheduledTask>
                                    run = call.getArgument(1);
                            tasks.add(() -> run.accept(null));
                            return null;
                        })
                .when(global)
                .runDelayed(any(), any(), anyLong());
        var server =
                proxy(
                        org.bukkit.Server.class,
                        (self, method, args) ->
                                switch (method.getName()) {
                                    case "getPluginManager" -> manager;
                                    case "getGlobalRegionScheduler" -> global;
                                    default -> List.of();
                                });
        var plugin =
                proxy(
                        org.bukkit.plugin.Plugin.class,
                        (self, method, args) ->
                                method.getName().equals("getLogger")
                                        ? java.util.logging.Logger.getAnonymousLogger()
                                        : method.getName().equals("isEnabled") ? false : server);
        gateway = new SpectatorProtocolGateway(plugin, viewerId::equals, inventory -> false);
        viewer =
                new User(
                        null,
                        ConnectionState.PLAY,
                        ClientVersion.V_26_3,
                        new UserProfile(viewerId, "viewer")) {
                    @Override
                    public void sendPacket(PacketWrapper<?> packet) {
                        api.packets.add(packet);
                    }
                };
        api.users.put(viewerId, viewer);
        player = player(viewerId, 1, org.bukkit.GameMode.SPECTATOR);
        gateway.onJoin(new PlayerJoinEvent(player, (Component) null));
        target = player(targetId, 2, org.bukkit.GameMode.ADVENTURE);
        gateway.onJoin(new PlayerJoinEvent(target, (Component) null));
        gateway.bindControls(player, Set.of(2), dispatched::add);
        api.packets.clear();
    }

    @AfterEach
    void stop() {
        try {
            if (gateway != null) {
                if (player != null)
                    gateway.onQuit(
                            new org.bukkit.event.player.PlayerQuitEvent(
                                    player,
                                    (Component) null,
                                    org.bukkit.event.player.PlayerQuitEvent.QuitReason
                                            .DISCONNECTED));
                gateway.close();
            }
        } finally {
            PacketEvents.setAPI(previous);
        }
    }

    @Test
    void blocksMutationButLeavesChatMovementAndNormalPlayersAlone() {
        for (Client type :
                List.of(
                        Client.INTERACT_ENTITY,
                        Client.ATTACK,
                        Client.STEER_VEHICLE,
                        Client.CREATIVE_INVENTORY_ACTION,
                        Client.PICK_ITEM,
                        Client.PICK_ITEM_FROM_BLOCK,
                        Client.PICK_ITEM_FROM_ENTITY,
                        Client.SPECTATE_ENTITY)) {
            var event = new Received(type, viewer, player, null);
            gateway.onPacketReceive(event);
            assertTrue(event.isCancelled(), type.name());
        }
        for (Client type : List.of(Client.CHAT_MESSAGE, Client.PLAYER_POSITION)) {
            var event = new Received(type, viewer, player, null);
            gateway.onPacketReceive(event);
            assertFalse(event.isCancelled());
        }
        gateway.onModeChange(
                new org.bukkit.event.player.PlayerGameModeChangeEvent(
                        player,
                        org.bukkit.GameMode.ADVENTURE,
                        org.bukkit.event.player.PlayerGameModeChangeEvent.Cause.PLUGIN,
                        null));
        var normal = new Received(Client.ATTACK, viewer, player, null);
        gateway.onPacketReceive(normal);
        assertFalse(normal.isCancelled());
    }

    @Test
    void projectsLoginAndDimensionChangesIncludingPreviousMode() {
        var join =
                new Sent(
                        Server.JOIN_GAME,
                        viewer,
                        new WrapperPlayServerJoinGame(
                                1,
                                false,
                                GameMode.SPECTATOR,
                                GameMode.SPECTATOR,
                                List.of(),
                                null,
                                (DimensionTypeRef) null,
                                null,
                                "minecraft:overworld",
                                0L,
                                10,
                                10,
                                10,
                                false,
                                false,
                                false,
                                false,
                                false,
                                null,
                                0,
                                63,
                                false,
                                false));
        gateway.onPacketSend(join);
        var login = assertInstanceOf(WrapperPlayServerJoinGame.class, join.getLastUsedWrapper());
        assertEquals(GameMode.ADVENTURE, login.getGameMode());
        assertEquals(GameMode.ADVENTURE, login.getPreviousGameMode());
        var respawn =
                new Sent(
                        Server.RESPAWN,
                        viewer,
                        new WrapperPlayServerRespawn(
                                (DimensionTypeRef) null,
                                "minecraft:overworld",
                                null,
                                0L,
                                GameMode.SPECTATOR,
                                GameMode.SPECTATOR,
                                false,
                                false,
                                (byte) 0,
                                null,
                                0,
                                63));
        gateway.onPacketSend(respawn);
        var dimension =
                assertInstanceOf(WrapperPlayServerRespawn.class, respawn.getLastUsedWrapper());
        assertEquals(GameMode.ADVENTURE, dimension.getGameMode());
        assertEquals(GameMode.ADVENTURE, dimension.getPreviousGameMode());
    }

    @Test
    void blocksDiggingAndCoalescesUseOnBlockAndUseInAir() {
        var block = new Vector3i(5, 64, 6);
        var dig =
                new Received(
                        Client.PLAYER_DIGGING,
                        viewer,
                        player,
                        new WrapperPlayClientPlayerDigging(
                                DiggingAction.DROP_ITEM, block, BlockFace.UP, 4));
        var place =
                new Received(
                        Client.PLAYER_BLOCK_PLACEMENT,
                        viewer,
                        player,
                        new WrapperPlayClientPlayerBlockPlacement(
                                InteractionHand.MAIN_HAND,
                                block,
                                BlockFace.UP,
                                new Vector3f(0, 0, 0),
                                null,
                                false,
                                false,
                                5));
        var use =
                new Received(
                        Client.USE_ITEM,
                        viewer,
                        player,
                        new WrapperPlayClientUseItem(InteractionHand.MAIN_HAND, 6));
        for (var event : List.of(dig, place, use)) {
            gateway.onPacketReceive(event);
            assertTrue(event.isCancelled());
            tasks.removeFirst().run();
        }
        assertEquals(3, resyncs);
        assertEquals(3, api.packets.size());
        assertEquals(List.of(new SpectatorControlAction(2, true, false)), dispatched);
    }

    @Test
    void retiresBothSidesOfVisibilityAndReplacesRespawnIds() {
        var matrix = new VisibilityMatrix();
        matrix.change(viewerId, 2, false);
        matrix.change(targetId, 1, false);
        matrix.replace(2, 3);
        assertEquals(Set.of(3), matrix.targets(viewerId));
        matrix.disconnect(targetId, 3);
        assertTrue(matrix.targets(viewerId).isEmpty());
        assertTrue(matrix.targets(targetId).isEmpty());
    }

    @Test
    void dispatchesOnEntityThreadAndDropsObsoleteBindings() {
        var use =
                new Received(
                        Client.USE_ITEM,
                        viewer,
                        player,
                        new WrapperPlayClientUseItem(InteractionHand.MAIN_HAND, 7));
        gateway.onPacketReceive(use);
        assertTrue(use.isCancelled());
        assertTrue(dispatched.isEmpty());
        assertInstanceOf(WrapperPlayServerAcknowledgeBlockChanges.class, api.packets.getFirst());
        tasks.removeFirst().run();
        assertEquals(List.of(new SpectatorControlAction(2, true, false)), dispatched);
        assertEquals(1, resyncs);
        gateway.onPacketReceive(new Received(Client.PUNCH, viewer, player, null));
        gateway.bindControls(player, Set.of(2), ignored -> fail());
        tasks.removeFirst().run();
        assertEquals(1, dispatched.size());
    }

    @Test
    void inventoryPredictionsAreCorrectedAndOnlyReadOnlyMenusPassThrough() {
        var controls = new SpectatorInput.Controls(Set.of(2), dispatched::add);
        assertNull(SpectatorInput.click(true, 4, 38, true, 0, controls));
        assertTrue(SpectatorInput.click(false, 4, 38, true, 0, controls).resync());
        assertNull(SpectatorInput.click(true, 0, 38, true, 0, controls).action());
        assertNull(SpectatorInput.click(false, 0, 38, false, 0, controls).action());
        assertNull(SpectatorInput.click(false, 0, 37, true, 0, controls).action());
        assertNull(SpectatorInput.use(true, 2, true, true, controls).action());
        assertNull(SpectatorInput.use(false, 2, false, true, controls).action());
        var click =
                new Received(
                        Client.CLICK_WINDOW,
                        viewer,
                        player,
                        new WrapperPlayClientClickWindow(
                                0,
                                0,
                                38,
                                0,
                                WrapperPlayClientClickWindow.WindowClickType.PICKUP,
                                Map.of(),
                                Optional.empty()));
        gateway.onPacketReceive(click);
        assertTrue(click.isCancelled());
        assertInstanceOf(WrapperPlayServerSetCursorItem.class, api.packets.getFirst());
        tasks.removeFirst().run();
        assertEquals(1, resyncs);
        assertEquals(List.of(new SpectatorControlAction(2, false, true)), dispatched);
    }

    @Test
    void filtersTrackerPacketsWithoutTouchingTabAndRewritesMode() {
        var mode =
                new Sent(
                        Server.CHANGE_GAME_STATE,
                        viewer,
                        new WrapperPlayServerChangeGameState(
                                WrapperPlayServerChangeGameState.Reason.CHANGE_GAME_MODE, 3F));
        gateway.onPacketSend(mode);
        assertEquals(2F, ((WrapperPlayServerChangeGameState) mode.getLastUsedWrapper()).getValue());
        gateway.setVisible(viewerId, targetId, false);
        gateway.setVisible(viewerId, targetId, false);
        assertEquals(1, api.packets.size());
        var destroy =
                assertInstanceOf(WrapperPlayServerDestroyEntities.class, api.packets.getFirst());
        assertArrayEquals(new int[] {2}, destroy.getEntityIds());
        var spawn =
                new Sent(
                        Server.SPAWN_ENTITY,
                        viewer,
                        new WrapperPlayServerSpawnEntity(
                                2,
                                Optional.of(targetId),
                                EntityTypes.PLAYER,
                                new Vector3d(0, 0, 0),
                                0,
                                0,
                                0,
                                0,
                                Optional.empty()));
        gateway.onPacketSend(spawn);
        assertTrue(spawn.isCancelled());
        var passengers =
                new Sent(
                        Server.SET_PASSENGERS,
                        viewer,
                        new WrapperPlayServerSetPassengers(4, new int[] {2, 3}));
        gateway.onPacketSend(passengers);
        assertArrayEquals(
                new int[] {3},
                ((WrapperPlayServerSetPassengers) passengers.getLastUsedWrapper()).getPassengers());
        var data =
                new WrapperPlayServerEntityMetadata(
                        2, List.of(new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0x62)));
        var hidden = new Sent(Server.ENTITY_METADATA, viewer, data);
        gateway.onPacketSend(hidden);
        assertTrue(hidden.isCancelled());
        var info = new PlayerInfo(targetId);
        info.setListed(false);
        var tab =
                new Sent(
                        Server.PLAYER_INFO_UPDATE,
                        viewer,
                        new WrapperPlayServerPlayerInfoUpdate(
                                WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED, info));
        gateway.onPacketSend(tab);
        assertTrue(
                ((WrapperPlayServerPlayerInfoUpdate) tab.getLastUsedWrapper())
                        .getEntries()
                        .getFirst()
                        .isListed());
        assertFalse(tab.isCancelled());
        gateway.onQuit(
                new org.bukkit.event.player.PlayerQuitEvent(
                        player,
                        (Component) null,
                        org.bukkit.event.player.PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertFalse(gateway.isProjectedSpectator(viewerId));
    }

    private Set<Player> tracking;

    private void teleport(double distance) {
        gateway.onTeleport(
                new PlayerTeleportEvent(
                        target,
                        new Location(world, 0, 64, 0),
                        new Location(world, distance, 64, 0)));
    }

    private void assertSuppressed(boolean expected) {
        var point = new Vector3d(3, 64, 0);
        var zero = new Vector3d(0, 0, 0);
        for (var event :
                List.of(
                        new Sent(
                                Server.ENTITY_RELATIVE_MOVE,
                                viewer,
                                new WrapperPlayServerEntityRelativeMove(2, .1, 0, 0, true)),
                        new Sent(
                                Server.ENTITY_RELATIVE_MOVE_AND_ROTATION,
                                viewer,
                                new WrapperPlayServerEntityRelativeMoveAndRotation(
                                        2, .1, 0, 0, 0, 0, true)),
                        new Sent(
                                Server.ENTITY_TELEPORT,
                                viewer,
                                new WrapperPlayServerEntityTeleport(2, point, 0, 0, true)),
                        new Sent(
                                Server.ENTITY_POSITION_SYNC,
                                viewer,
                                new WrapperPlayServerEntityPositionSync(
                                        2, new EntityPositionData(point, zero, 0, 0), true)),
                        new Sent(
                                Server.ENTITY_VELOCITY,
                                viewer,
                                new WrapperPlayServerEntityVelocity(2, zero)),
                        new Sent(
                                Server.ENTITY_METADATA,
                                viewer,
                                new WrapperPlayServerEntityMetadata(2, List.of())),
                        new Sent(
                                Server.ENTITY_HEAD_LOOK,
                                viewer,
                                new WrapperPlayServerEntityHeadLook(2, 0)))) {
            gateway.onPacketSend(event);
            assertEquals(expected, event.isCancelled(), event.getPacketType().toString());
        }
        var destroy =
                new Sent(Server.DESTROY_ENTITIES, viewer, new WrapperPlayServerDestroyEntities(2));
        gateway.onPacketSend(destroy);
        assertFalse(destroy.isCancelled());
        var other =
                new Sent(
                        Server.ENTITY_VELOCITY,
                        viewer,
                        new WrapperPlayServerEntityVelocity(3, zero));
        gateway.onPacketSend(other);
        assertFalse(other.isCancelled());
    }

    @Test
    void teleportDestroysImmediatelyAndOnlyLatestDestinationSpawnsNextTick() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            teleport(3);
            assertArrayEquals(
                    new int[] {2},
                    assertInstanceOf(WrapperPlayServerDestroyEntities.class, api.packets.getFirst())
                            .getEntityIds());
            teleport(9);
            assertEquals(1, api.packets.size());
            assertSuppressed(true);
            tasks.removeFirst().run();
            snapshots.verifyNoInteractions();
            assertSuppressed(true);
            var position = new Vector3d(9, 64, 0);
            var snapshot =
                    new PlayerTrackingSnapshot(
                            worldId,
                            2,
                            List.of(
                                    new WrapperPlayServerSpawnEntity(
                                            2,
                                            Optional.of(targetId),
                                            EntityTypes.PLAYER,
                                            position,
                                            0,
                                            0,
                                            0,
                                            0,
                                            Optional.empty()),
                                    new WrapperPlayServerEntityMetadata(
                                            2,
                                            List.of(
                                                    new EntityData<>(
                                                            0, EntityDataTypes.BYTE, (byte) 0x62))),
                                    new WrapperPlayServerEntityEquipment(
                                            2,
                                            List.of(
                                                    new Equipment(
                                                            EquipmentSlot.HELMET,
                                                            com.github.retrooper.packetevents
                                                                    .protocol.item.ItemStack
                                                                    .EMPTY))),
                                    new WrapperPlayServerEntityHeadLook(2, 0)));
            snapshots
                    .when(() -> PlayerTrackingSnapshot.capture(target, player))
                    .thenReturn(snapshot);
            tasks.removeFirst().run();
            assertEquals(snapshot.packets(), api.packets.subList(1, api.packets.size()));
            assertEquals(
                    position,
                    assertInstanceOf(WrapperPlayServerSpawnEntity.class, api.packets.get(1))
                            .getPosition());
            var data =
                    new Sent(Server.ENTITY_METADATA, viewer, (PacketWrapper<?>) api.packets.get(2));
            gateway.onPacketSend(data);
            assertFalse(data.isCancelled());
            assertEquals(
                    (byte) 0x42,
                    ((WrapperPlayServerEntityMetadata) data.getLastUsedWrapper())
                            .getEntityMetadata()
                            .getFirst()
                            .getValue());
            assertSuppressed(false);
        }
    }

    @Test
    void foliaWithoutTeleportEventWaitsForPlacementBeforeSchedulingTheSnapshot() {
        var host =
                mock(
                        org.bukkit.plugin.Plugin.class,
                        withSettings()
                                .extraInterfaces(SpectatorProtocolGateway.AsyncTeleportHost.class));
        when(((SpectatorProtocolGateway.AsyncTeleportHost) host).playerPackets())
                .thenReturn(gateway);
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            assertSame(
                    placement,
                    SpectatorProtocolGateway.teleportAsync(
                            host, target, new Location(world, 6, 64, 0)));
            assertTrue(tasks.isEmpty());
            assertInstanceOf(WrapperPlayServerDestroyEntities.class, api.packets.getFirst());
            assertSuppressed(true);
            placement.complete(true);
            snapshots.verifyNoInteractions();
            tasks.removeFirst().run();
            snapshots.verify(() -> PlayerTrackingSnapshot.capture(target, player));
            assertSuppressed(false);
        }
    }

    private void quit(Player player) {
        gateway.onQuit(
                new org.bukkit.event.player.PlayerQuitEvent(
                        player,
                        (Component) null,
                        org.bukkit.event.player.PlayerQuitEvent.QuitReason.DISCONNECTED));
    }

    @Test
    void quitDuringBlinkCannotBlackHoleRecycledEntityOrNewConnection() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            teleport(5);
            assertSuppressed(true);
            var old = target;
            quit(old);
            target = player(targetId, 3, org.bukkit.GameMode.ADVENTURE);
            gateway.onJoin(new PlayerJoinEvent(target, (Component) null));
            gateway.onJoin(
                    new PlayerJoinEvent(
                            player(UUID.randomUUID(), 2, org.bukkit.GameMode.ADVENTURE),
                            (Component) null));
            quit(old);
            tasks.removeFirst().run();
            snapshots.verifyNoInteractions();
            assertSuppressed(false);
            var move =
                    new Sent(
                            Server.ENTITY_RELATIVE_MOVE,
                            viewer,
                            new WrapperPlayServerEntityRelativeMove(3, .25, 0, 0, true));
            gateway.onPacketSend(move);
            assertFalse(move.isCancelled());
        }
    }

    @Test
    void viewerReplacedDuringBlinkDropsOldRowAndLateDisconnect() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            teleport(5);
            assertSuppressed(true);
            var old = player;
            quit(old);
            player = player(viewerId, 4, org.bukkit.GameMode.ADVENTURE);
            var oldUser = viewer;
            viewer =
                    new User(
                            null,
                            ConnectionState.PLAY,
                            ClientVersion.V_26_3,
                            new UserProfile(viewerId, "viewer"));
            api.users.put(viewerId, viewer);
            gateway.onJoin(new PlayerJoinEvent(player, (Component) null));
            gateway.onUserDisconnect(
                    new com.github.retrooper.packetevents.event.UserDisconnectEvent(oldUser));
            quit(old);
            tasks.removeFirst().run();
            assertSuppressed(false);
            gateway.setVisible(viewerId, targetId, false);
            assertSuppressed(true);
            snapshots.verifyNoInteractions();
        }
    }

    @Test
    void abruptChannelClosePurgesViewerWithoutBukkitQuit() {
        gateway.setVisible(viewerId, targetId, false);
        assertSuppressed(true);
        gateway.onUserDisconnect(
                new com.github.retrooper.packetevents.event.UserDisconnectEvent(viewer));
        tasks.removeFirst().run();
        assertSuppressed(false);
    }

    @Test
    void concurrentHideAndRetireLeaveNoSuppression() throws Exception {
        for (int i = 0; i < 40; i++) {
            var old = target;
            var ready = new java.util.concurrent.CyclicBarrier(2);
            var thread =
                    java.util.concurrent.CompletableFuture.runAsync(
                            () -> {
                                try {
                                    ready.await(5, java.util.concurrent.TimeUnit.SECONDS);
                                } catch (Exception e) {
                                    throw new AssertionError(e);
                                }
                                gateway.setVisible(viewerId, targetId, false);
                            });
            ready.await(5, java.util.concurrent.TimeUnit.SECONDS);
            quit(old);
            thread.join();
            target = player(targetId, 2, org.bukkit.GameMode.ADVENTURE);
            gateway.onJoin(new PlayerJoinEvent(target, (Component) null));
            assertSuppressed(false);
        }
    }

    @Test
    void untrackAndTargetReplacementRetirePendingBlinkTokens() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            teleport(4);
            var untrack = mock(io.papermc.paper.event.player.PlayerUntrackEntityEvent.class);
            when(untrack.getPlayer()).thenReturn(player);
            when(untrack.getEntity()).thenReturn(target);
            gateway.onUntrack(untrack);
            assertSuppressed(false);
            tasks.removeFirst().run();
            teleport(4);
            gateway.onJoin(
                    new PlayerJoinEvent(
                            player(targetId, 3, org.bukkit.GameMode.ADVENTURE), (Component) null));
            assertSuppressed(false);
            tasks.removeFirst().run();
            snapshots.verifyNoInteractions();
        }
    }

    @Test
    void microTeleportsAndDimensionChangesKeepNativeTracking() {
        teleport(2.999);
        gateway.onTeleport(
                new PlayerTeleportEvent(
                        target,
                        new Location(world, 0, 0, 0),
                        new Location(mock(World.class), 9, 0, 0)));
        assertTrue(tasks.isEmpty());
        assertTrue(api.packets.isEmpty());
        assertSuppressed(false);
    }

    @Test
    void hiddenSpectatorDoesNotBlinkToNormalViewer() {
        gateway.setVisible(targetId, viewerId, false);
        api.packets.clear();
        gateway.onTeleport(
                new PlayerTeleportEvent(
                        player, new Location(world, 0, 0, 0), new Location(world, 4, 0, 0)));
        assertTrue(tasks.isEmpty());
        assertTrue(api.packets.isEmpty());
    }

    @Test
    void hidingOrLosingTrackingDuringBlinkCannotLeaveAReveal() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            teleport(5);
            tasks.removeFirst().run();
            assertSuppressed(false);
            snapshots.verify(() -> PlayerTrackingSnapshot.capture(target, player));
            teleport(6);
            gateway.setVisible(viewerId, targetId, false);
            tasks.removeFirst().run();
            snapshots.verifyNoMoreInteractions();
            assertTrue(
                    api.packets.stream()
                            .allMatch(WrapperPlayServerDestroyEntities.class::isInstance));
            assertSuppressed(true);
        }
    }

    @Test
    void discreetPlayersHearNoFootstepsAndSeeEmptyHandsWhileSpectatorsMissNothing() {
        var participant =
                new User(
                        null,
                        ConnectionState.PLAY,
                        ClientVersion.V_26_3,
                        new UserProfile(targetId, "target"));
        var item = ItemStack.builder().type(ItemTypes.LEATHER_BOOTS).build();
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(any(org.bukkit.entity.Entity.class)))
                    .thenReturn(true);
            var mate = player(UUID.randomUUID(), 3, org.bukkit.GameMode.ADVENTURE);
            gateway.onJoin(new PlayerJoinEvent(mate, (Component) null));
            snapshots
                    .when(() -> PlayerTrackingSnapshot.hands(mate, target))
                    .thenReturn(List.of(new Equipment(EquipmentSlot.MAIN_HAND, item)));
            assertFalse(sound(participant, SoundCategory.PLAYER).isCancelled());
            api.packets.clear();
            gateway.setDiscreet(targetId, true);
            assertEquals(List.of(3), resentHands(), "hands already shown must be replaced");
            gateway.setDiscreet(targetId, true);
            gateway.setDiscreet(viewerId, true);
            assertEquals(List.of(), resentHands(), "nothing changed for either view");
            for (var category : SoundCategory.values()) {
                assertEquals(
                        category == SoundCategory.PLAYER,
                        sound(participant, category).isCancelled(),
                        category.name());
                assertFalse(sound(viewer, category).isCancelled(), "spectators hear everything");
            }
            var worn = worn(participant, 3, item);
            assertTrue(worn.get(EquipmentSlot.MAIN_HAND).isEmpty());
            assertTrue(worn.get(EquipmentSlot.OFF_HAND).isEmpty());
            assertSame(item, worn.get(EquipmentSlot.BOOTS));
            assertSame(item, worn(participant, 2, item).get(EquipmentSlot.MAIN_HAND), "own hands");
            assertSame(item, worn(participant, 99, item).get(EquipmentSlot.MAIN_HAND), "mobs");
            assertSame(item, worn(viewer, 2, item).get(EquipmentSlot.MAIN_HAND), "spectators");

            gateway.setDiscreet(targetId, false);
            assertEquals(List.of(3), resentHands(), "a released view shows the real hands");
            assertFalse(sound(participant, SoundCategory.PLAYER).isCancelled());
            assertSame(item, worn(participant, 3, item).get(EquipmentSlot.MAIN_HAND));

            gateway.setDiscreet(targetId, true);
            gateway.onQuit(
                    new org.bukkit.event.player.PlayerQuitEvent(
                            target,
                            (Component) null,
                            org.bukkit.event.player.PlayerQuitEvent.QuitReason.DISCONNECTED));
            assertFalse(
                    sound(participant, SoundCategory.PLAYER).isCancelled(), "retired connection");
            var replacement = player(targetId, 4, org.bukkit.GameMode.ADVENTURE);
            gateway.onJoin(new PlayerJoinEvent(replacement, (Component) null));
            assertFalse(sound(participant, SoundCategory.PLAYER).isCancelled());
            assertSame(item, worn(participant, 3, item).get(EquipmentSlot.MAIN_HAND));
        }
    }

    private List<Integer> resentHands() {
        var ids =
                api.packets.stream()
                        .filter(WrapperPlayServerEntityEquipment.class::isInstance)
                        .map(packet -> ((WrapperPlayServerEntityEquipment) packet).getEntityId())
                        .toList();
        api.packets.clear();
        return ids;
    }

    private Sent sound(User receiver, SoundCategory category) {
        var event =
                new Sent(
                        Server.SOUND_EFFECT,
                        receiver,
                        new WrapperPlayServerSoundEffect(
                                Sounds.BLOCK_WOOD_STEP,
                                category,
                                new Vector3d(0, 64, 0),
                                .15F,
                                1F));
        gateway.onPacketSend(event);
        return event;
    }

    private Map<EquipmentSlot, ItemStack> worn(User receiver, int entity, ItemStack item) {
        var event =
                new Sent(
                        Server.ENTITY_EQUIPMENT,
                        receiver,
                        new WrapperPlayServerEntityEquipment(
                                entity,
                                List.of(
                                        new Equipment(EquipmentSlot.MAIN_HAND, item),
                                        new Equipment(EquipmentSlot.OFF_HAND, item),
                                        new Equipment(EquipmentSlot.BOOTS, item))));
        gateway.onPacketSend(event);
        assertFalse(event.isCancelled());
        Map<EquipmentSlot, ItemStack> result = new HashMap<>();
        ((WrapperPlayServerEntityEquipment) event.getLastUsedWrapper())
                .getEquipment()
                .forEach(piece -> result.put(piece.getSlot(), piece.getItem()));
        return result;
    }

    @Test
    void metadataPreservesEveryOtherFlagOnTheWire() {
        var packet =
                new Sent(
                        Server.ENTITY_METADATA,
                        viewer,
                        new WrapperPlayServerEntityMetadata(
                                2,
                                List.of(new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0x62))));
        gateway.onPacketSend(packet);
        assertEquals(
                (byte) 0x42,
                ((WrapperPlayServerEntityMetadata) packet.getLastUsedWrapper())
                        .getEntityMetadata()
                        .getFirst()
                        .getValue());
    }

    @Test
    void failedSnapshotDoesNotShortCircuitTheNextShow() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(target)).thenReturn(true);
            snapshots
                    .when(() -> PlayerTrackingSnapshot.capture(target, player))
                    .thenThrow(new IllegalStateException("capture"))
                    .thenReturn(new PlayerTrackingSnapshot(worldId, 2, List.of()));
            gateway.setVisible(viewerId, targetId, false);
            gateway.setVisible(viewerId, targetId, true);
            gateway.setVisible(viewerId, targetId, true);
            snapshots.verify(
                    () -> PlayerTrackingSnapshot.capture(target, player),
                    org.mockito.Mockito.times(2));
            assertSuppressed(false);
        }
    }

    @Test
    void rejectedDestroyAndCaptureDoNotStrandAnotherViewer() {
        try (var bukkit = mockStatic(Bukkit.class);
                var snapshots = mockStatic(PlayerTrackingSnapshot.class)) {
            var broken = player(UUID.randomUUID(), 3, org.bukkit.GameMode.ADVENTURE);
            gateway.onJoin(new PlayerJoinEvent(broken, (Component) null));
            api.broken = broken;
            tracking = new LinkedHashSet<>(List.of(broken, player));
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(broken)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            snapshots
                    .when(() -> PlayerTrackingSnapshot.capture(target, broken))
                    .thenThrow(new IllegalStateException("broken"));
            teleport(6);
            assertSuppressed(true);
            tasks.removeFirst().run();
            snapshots.verify(() -> PlayerTrackingSnapshot.capture(target, broken));
            snapshots.verify(() -> PlayerTrackingSnapshot.capture(target, player));
            assertSuppressed(false);
        }
    }

    @Test
    void refusedSpectatorModeDoesNotInstallPassiveFlags() {
        var player = org.mockito.Mockito.mock(Player.class);
        org.mockito.Mockito.when(player.getGameMode()).thenReturn(org.bukkit.GameMode.ADVENTURE);
        SpectatorStateService.apply(player, true);
        org.mockito.Mockito.verify(player).setGameMode(org.bukkit.GameMode.SPECTATOR);
        org.mockito.Mockito.verify(player, org.mockito.Mockito.never()).setNoPhysics(true);
        org.mockito.Mockito.verify(player, org.mockito.Mockito.never()).setInvulnerable(true);
        org.mockito.Mockito.verify(player, org.mockito.Mockito.never()).setFlying(true);
    }

    private static WrapperPlayServerTeams team(String id, TeamMode mode, String... names) {
        return new WrapperPlayServerTeams(id, mode, (ScoreBoardTeamInfo) null, List.of(names));
    }

    @Test
    void viewerProjectionRestoresOnlyTheLatestMembershipAndNeverCrossesConnections() {
        var first = new SpectatorTeams();
        var second = new SpectatorTeams();
        var sent = new ArrayList<WrapperPlayServerTeams>();
        assertTrue(
                first.observe(team("red", TeamMode.CREATE, "Self", "Guest", "Runner"), sent::add));
        assertTrue(first.observe(team("blue", TeamMode.CREATE), sent::add));
        first.show(Set.of("Self", "Guest"), sent::add);
        first.show(Set.of("Self", "Guest"), sent::add);
        assertEquals(1, sent.size());
        var virtual = sent.removeFirst();
        assertEquals(TeamMode.CREATE, virtual.getTeamMode());
        assertEquals(
                OptionData.FRIENDLY_CAN_SEE_INVISIBLE,
                virtual.getTeamInfo().orElseThrow().getOptionData());
        assertEquals(
                NameTagVisibility.NEVER, virtual.getTeamInfo().orElseThrow().getTagVisibility());
        assertFalse(first.observe(team("red", TeamMode.REMOVE_ENTITIES, "Guest"), sent::add));
        assertTrue(second.observe(team("blue", TeamMode.ADD_ENTITIES, "Guest"), sent::add));
        var mixed = team("blue", TeamMode.ADD_ENTITIES, "Guest", "Runner");
        assertTrue(first.observe(mixed, sent::add));
        assertEquals(List.of("Runner"), List.copyOf(mixed.getPlayers()));
        assertTrue(sent.isEmpty());
        first.show(Set.of("Self", "New"), sent::add);
        assertEquals(
                List.of(TeamMode.REMOVE_ENTITIES, TeamMode.ADD_ENTITIES, TeamMode.ADD_ENTITIES),
                sent.stream().map(WrapperPlayServerTeams::getTeamMode).toList());
        assertEquals("blue", sent.getLast().getTeamName());
        assertEquals(Set.of("Guest"), Set.copyOf(sent.getLast().getPlayers()));
        sent.clear();
        assertTrue(first.observe(team("red", TeamMode.REMOVE), sent::add));
        first.show(Set.of(), sent::add);
        assertEquals(1, sent.size());
        assertEquals(virtual.getTeamName(), sent.getFirst().getTeamName());
        assertEquals(TeamMode.REMOVE, sent.getFirst().getTeamMode());
    }

    @Test
    void realTeamCanClaimVirtualNameAndRebuildWhileTheViewerIsWatching() {
        var teams = new SpectatorTeams();
        var sent = new ArrayList<WrapperPlayServerTeams>();
        teams.show(Set.of("Self", "A", "B"), sent::add);
        var original = sent.removeFirst().getTeamName();
        var collision = team(original, TeamMode.CREATE, "A", "Player");
        assertTrue(teams.observe(collision, sent::add));
        assertEquals(List.of("Player"), List.copyOf(collision.getPlayers()));
        assertEquals(TeamMode.REMOVE, sent.getFirst().getTeamMode());
        var replacement = sent.getLast();
        assertNotEquals(original, replacement.getTeamName());
        assertEquals(Set.of("Self", "A", "B"), Set.copyOf(replacement.getPlayers()));
        sent.clear();
        assertTrue(teams.observe(team(original, TeamMode.REMOVE), sent::add));
        var rebuilt = team(original, TeamMode.CREATE, "B", "Self");
        assertTrue(teams.observe(rebuilt, sent::add));
        assertTrue(rebuilt.getPlayers().isEmpty());
        assertFalse(teams.observe(team(original, TeamMode.REMOVE_ENTITIES, "Self"), sent::add));
        teams.show(Set.of(), sent::add);
        assertEquals(2, sent.size());
        assertEquals(replacement.getTeamName(), sent.getFirst().getTeamName());
        assertEquals(original, sent.getLast().getTeamName());
        assertEquals(Set.of("B"), Set.copyOf(sent.getLast().getPlayers()));
    }

    @Test
    void ghostChangesOnlyGlowAndInvisibilityAndPreservesDistanceBoundaries() {
        for (int flags = 0; flags < 256; flags++)
            assertEquals(
                    (flags & ~0x40) | 0x20,
                    Byte.toUnsignedInt(SpectatorProtocolGateway.ghostFlags((byte) flags)));
        var view = SpectatorView.VISIBLE;
        assertEquals(SpectatorView.Detail.NONE, view.detail(1.99 * 1.99));
        assertEquals(SpectatorView.Detail.LABEL, view.detail(4));
        assertEquals(SpectatorView.Detail.LABEL, view.detail(256));
        assertEquals(SpectatorView.Detail.BODY, view.detail(16.01 * 16.01));
        assertEquals(SpectatorView.Detail.BODY, view.detail(1024));
        assertEquals(SpectatorView.Detail.NONE, view.detail(32.01 * 32.01));
        assertEquals(SpectatorView.Detail.NONE, SpectatorView.HIDDEN.detail(9));
    }

    @Test
    void viewerPreferenceDefaultsToVisibleAndAlternatesWithHidden() {
        var viewer = mock(Player.class);
        var data = mock(org.bukkit.persistence.PersistentDataContainer.class);
        when(viewer.getPersistentDataContainer()).thenReturn(data);
        var key = org.bukkit.NamespacedKey.fromString("championshipscore:spectator_view");
        var type = org.bukkit.persistence.PersistentDataType.STRING;
        assertArrayEquals(
                new SpectatorView[] {SpectatorView.VISIBLE, SpectatorView.HIDDEN},
                SpectatorView.values());
        assertEquals(SpectatorView.VISIBLE, SpectatorView.read(viewer));
        for (String legacy : List.of("DIM", "FULL", "VISIBLE", "unknown")) {
            when(data.get(key, type)).thenReturn(legacy);
            assertEquals(SpectatorView.VISIBLE, SpectatorView.read(viewer));
        }
        assertEquals(SpectatorView.HIDDEN, SpectatorView.cycle(viewer));
        verify(data).set(key, type, "HIDDEN");
        when(data.get(key, type)).thenReturn("HIDDEN");
        assertEquals(SpectatorView.HIDDEN, SpectatorView.read(viewer));
        assertEquals(SpectatorView.VISIBLE, SpectatorView.cycle(viewer));
        verify(data).set(key, type, "VISIBLE");
    }
}

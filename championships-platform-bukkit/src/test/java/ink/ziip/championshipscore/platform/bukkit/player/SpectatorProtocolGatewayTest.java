package ink.ziip.championshipscore.platform.bukkit.player;

import static org.junit.jupiter.api.Assertions.*;

import com.github.retrooper.packetevents.*;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.*;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.entity.data.*;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.*;
import com.github.retrooper.packetevents.protocol.player.*;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.dimension.DimensionTypeRef;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.*;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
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
        final List<Object> packets = new ArrayList<>();

        @Override
        public PlayerManager getPlayerManager() {
            return proxy(
                    PlayerManager.class,
                    (self, method, args) -> {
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
                            case "getEntityId" -> entity;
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
        var server =
                proxy(
                        org.bukkit.Server.class,
                        (self, method, args) ->
                                method.getName().equals("getPluginManager") ? manager : List.of());
        var plugin =
                proxy(
                        org.bukkit.plugin.Plugin.class,
                        (self, method, args) ->
                                method.getName().equals("isEnabled") ? false : server);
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
        player = player(viewerId, 1, org.bukkit.GameMode.SPECTATOR);
        gateway.onJoin(new PlayerJoinEvent(player, (Component) null));
        gateway.onJoin(
                new PlayerJoinEvent(
                        player(targetId, 2, org.bukkit.GameMode.ADVENTURE), (Component) null));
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
}

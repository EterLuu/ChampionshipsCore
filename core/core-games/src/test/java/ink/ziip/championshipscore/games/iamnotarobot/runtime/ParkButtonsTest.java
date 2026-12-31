package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.Cell;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkScene;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Spot;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse.Room;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt.Button;
import ink.ziip.championshipscore.games.iamnotarobot.model.ButtonHunt.Color;
import ink.ziip.championshipscore.games.iamnotarobot.model.VerificationRun;
import ink.ziip.championshipscore.support.TestObjects;

import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.FaceAttachable.AttachedFace;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

class ParkButtonsTest {
    private final Player finder = mock(Player.class), partner = mock(Player.class);
    private final List<Player> players = List.of(finder, partner);
    private final RobotProps props = mock(RobotProps.class);
    private final World world = mock(World.class);
    private final ParkScene scene = new ParkScene(world, new Vector(100, 0, 0));
    private final ParkButtons park = new ParkButtons(scene, props);
    private final Block[] blocks = {mock(Block.class), mock(Block.class), mock(Block.class)};
    private final List<Button> draw =
            List.of(
                    new Button(
                            Color.RED, new Spot(new Cell(0, 1, 0), BlockFace.UP, BlockFace.NORTH)),
                    new Button(
                            Color.CYAN,
                            new Spot(new Cell(1, 1, 0), BlockFace.EAST, BlockFace.EAST)),
                    new Button(
                            Color.BLACK,
                            new Spot(new Cell(2, 1, 0), BlockFace.DOWN, BlockFace.WEST)));

    private void prepare() {
        for (var player : players) when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(finder.getName()).thenReturn("finder");
        try (var bukkit = mockStatic(Bukkit.class);
                var items = mockConstruction(ItemStack.class)) {
            for (int i = 0; i < 3; i++) {
                var data = mock(Switch.class);
                var powered = new AtomicBoolean();
                when(data.isPowered()).thenAnswer(call -> powered.get());
                doAnswer(
                                call -> {
                                    powered.set(call.getArgument(0));
                                    return null;
                                })
                        .when(data)
                        .setPowered(anyBoolean());
                when(world.getBlockAt(100 + i, 1, 0)).thenReturn(blocks[i]);
                when(blocks[i].getLocation()).thenReturn(new Location(world, 100 + i, 1, 0));
                when(blocks[i].getType()).thenReturn(i == 1 ? Material.CAVE_AIR : Material.AIR);
                var button = draw.get(i);
                bukkit.when(() -> Bukkit.createBlockData(button.color().material)).thenReturn(data);
                assertFalse(scene.supports(button));
                when(data.isSupported(blocks[i])).thenReturn(true);
                assertTrue(scene.supports(button));
                verify(data, atLeastOnce()).setFacing(button.spot().facing());
                verify(data, atLeastOnce())
                        .setAttachedFace(
                                List.of(AttachedFace.FLOOR, AttachedFace.WALL, AttachedFace.CEILING)
                                        .get(i));
            }
            park.prepare(draw);
            assertEquals(3, items.constructed().size());
        }
        for (var b : blocks) verify(b, never()).setBlockData(any(), anyBoolean());
    }

    @Test
    void onlyMainHandRightClicksReachTheHandlerAndVanillaStaysCancelled() {
        var session = mock(RobotSession.class);
        doReturn(mock(ArenaSlot.class)).when(session).slot();
        var events = new RobotEvents(session);
        var click = mock(PlayerInteractEvent.class);
        when(click.getPlayer()).thenReturn(finder);
        when(click.getClickedBlock()).thenReturn(blocks[0]);
        when(click.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(click.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
        events.interact(click);
        when(click.getHand()).thenReturn(EquipmentSlot.HAND);
        when(click.getAction()).thenReturn(Action.LEFT_CLICK_BLOCK);
        events.interact(click);
        verify(session, never()).interactPark(any(), any());
        when(click.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(session.interactPark(finder, blocks[0])).thenReturn(true, false);
        events.interact(click);
        events.interact(click);
        verify(session, times(2)).interactPark(finder, blocks[0]);
        verify(click, times(4)).setCancelled(true);
    }

    @Test
    void liveLanePressPowersOnceAndCompletesThroughTheSession() throws Exception {
        prepare();
        var run = new VerificationRun(1);
        run.arrive(1, 0);
        run.begin();
        run.completeWarehouse(20);
        run.begin();
        run.completeSlider(40);
        run.begin();
        run.completeJoint(60);
        var lane =
                new RobotSession.Lane(
                        new Vector(100, 0, 0),
                        null,
                        players.stream().map(Player::getUniqueId).toList(),
                        new int[] {0, 1},
                        props,
                        null,
                        0,
                        null,
                        List.of(),
                        null,
                        run,
                        null,
                        park);
        var session = mock(RobotSession.class, CALLS_REAL_METHODS);
        TestObjects.set(session, "lanes", List.of(lane));
        var sampling = mock(RobotSampling.class);
        TestObjects.set(session, "sampling", sampling);
        when(sampling.presentMembers(lane)).thenReturn(players);
        doReturn(100).when(session).elapsed();
        doReturn(true).when(session).liveLane(lane);
        doReturn(true).when(session).inWorld(any());
        doReturn(true).when(session).admitted(any());
        doNothing().when(session).opened(lane, Room.PARK);
        assertFalse(session.interactPark(finder, blocks[0]));
        run.begin();
        park.open(players, 80);
        for (var player : players) {
            verify(player).showTitle(any(Title.class));
            verify(props, times(3))
                    .give(eq(player), any(), any(), eq(RobotProps.SlotPolicy.HOTBAR));
        }
        doReturn(false).when(session).liveLane(lane);
        assertFalse(session.interactPark(finder, blocks[0]));
        doReturn(true).when(session).liveLane(lane);
        doReturn(false).when(session).admitted(finder);
        assertFalse(session.interactPark(finder, blocks[0]));
        doReturn(true).when(session).admitted(finder);
        assertFalse(session.interactPark(finder, mock(Block.class)));
        assertTrue(session.interactPark(finder, blocks[0]));
        assertFalse(session.interactPark(partner, blocks[0]));
        verify(blocks[0], times(2))
                .setBlockData(argThat(data -> ((Switch) data).isPowered()), eq(false));
        for (var player : players) verify(props).recover(player, RobotProps.Kind.PARK_FIRST);
        assertTrue(session.interactPark(partner, blocks[1]));
        assertEquals(Room.PARK, run.room());
        try (var bukkit = mockStatic(Bukkit.class)) {
            for (var player : players) {
                var id = player.getUniqueId();
                bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            }
            assertTrue(session.interactPark(finder, blocks[2]));
        }
        assertEquals(Room.SPRINT, run.room());
        assertEquals(40, run.time(Room.PARK));
        verify(session).opened(lane, Room.PARK);
        assertFalse(session.interactPark(finder, blocks[2]));
        park.reset();
        park.reset();
        for (int i = 0; i < 3; i++)
            verify(blocks[i]).setType(i == 1 ? Material.CAVE_AIR : Material.AIR, false);
    }

    @Test
    void hintsRepeatOnlyForRemainingButtonsAndReturningMembersReceiveOnlyMissingSamples() {
        prepare();
        park.open(players, 1);
        assertFalse(park.hintDue(1800));
        park.tick(1801, List.of());
        assertTrue(park.hintDue(1801));
        park.tick(1801, players);
        verify(partner, times(3))
                .playSound(
                        any(Location.class),
                        eq(Sound.BLOCK_NOTE_BLOCK_CHIME),
                        anyFloat(),
                        anyFloat());
        assertFalse(park.hintDue(1900));
        park.tick(1901, players);
        verify(partner, times(6))
                .playSound(
                        any(Location.class),
                        eq(Sound.BLOCK_NOTE_BLOCK_CHIME),
                        anyFloat(),
                        anyFloat());
        assertTrue(park.press(blocks[1], finder, players, 1950));
        assertFalse(park.hintDue(3749));
        park.remove(partner);
        clearInvocations(props, partner);
        park.welcome(partner);
        verify(props, times(2)).give(eq(partner), any(), any(), eq(RobotProps.SlotPolicy.HOTBAR));
        verify(props, never()).give(eq(partner), eq(RobotProps.Kind.PARK_SECOND), any(), any());
        park.tick(3750, players);
        verify(partner, times(2))
                .playSound(
                        any(Location.class),
                        eq(Sound.BLOCK_NOTE_BLOCK_CHIME),
                        anyFloat(),
                        anyFloat());
    }
}

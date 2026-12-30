package ink.ziip.championshipscore.games.frosthunter.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig.GateList;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.persistence.*;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

@org.junit.jupiter.api.extension.ExtendWith(
        ink.ziip.championshipscore.core.config.ConfigurationStateExtension.class)
class HuntGatesTest {
    private final World world = mock(World.class);
    private final Material[] blocks = {
        Material.AIR, Material.PACKED_ICE, Material.STONE, Material.AIR, Material.AIR
    };
    private int[] journal;
    private int failAt = -1;

    private HuntGates gates() {
        return new HuntGates(
                world,
                List.of(new BlockBox(new Vector(0, -10, 0), new Vector(3, -10, 0))),
                List.of(new BlockBox(new Vector(3, -10, 0), new Vector(4, -10, 0))));
    }

    @BeforeEach
    void setup() throws Exception {
        ink.ziip.championshipscore.support.MessageConfigurations.defaults();
        var chunk = mock(Chunk.class);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getChunkAt(0, 0)).thenReturn(chunk);
        var data = mock(PersistentDataContainer.class);
        when(chunk.getPersistentDataContainer()).thenReturn(data);
        when(data.get(any(), eq(PersistentDataType.INTEGER_ARRAY))).thenAnswer(call -> journal);
        doAnswer(
                        call -> {
                            journal = call.getArgument(2);
                            return null;
                        })
                .when(data)
                .set(any(), eq(PersistentDataType.INTEGER_ARRAY), any(int[].class));
        doAnswer(
                        call -> {
                            journal = null;
                            return null;
                        })
                .when(data)
                .remove(any(NamespacedKey.class));
        for (int i = 0; i < blocks.length; i++) {
            int x = i;
            var block = mock(Block.class);
            when(chunk.getBlock(x, -10, 0)).thenReturn(block);
            when(block.getType()).thenAnswer(call -> blocks[x]);
            doAnswer(
                            call -> {
                                blocks[x] = call.getArgument(0);
                                if (x == failAt) {
                                    failAt = -1;
                                    throw new IllegalStateException("partial");
                                }
                                return null;
                            })
                    .when(block)
                    .setType(any(), eq(false));
        }
    }

    private void restored() {
        assertArrayEquals(
                new Material[] {
                    Material.AIR, Material.PACKED_ICE, Material.STONE, Material.AIR, Material.AIR
                },
                blocks);
        assertNull(journal);
    }

    @ParameterizedTest
    @EnumSource(HuntTimeline.Phase.class)
    void abortAtAnyPhaseRestoresOnlyAuthoredAir(HuntTimeline.Phase phase) {
        var g = gates();
        g.seal();
        assertEquals(3, journal.length);
        assertEquals(Material.PACKED_ICE, blocks[0]);
        if (phase != HuntTimeline.Phase.PEACE) {
            g.openOuter();
            assertEquals(Material.AIR, blocks[0]);
            assertEquals(Material.PACKED_ICE, blocks[3]);
        }
        if (phase == HuntTimeline.Phase.OVERTIME || phase == HuntTimeline.Phase.END) g.openCenter();
        g.close();
        g.close();
        restored();
    }

    @ParameterizedTest
    @EnumSource(HuntTimeline.Phase.class)
    void sessionAbortReleasesGatesEvenIfAnotherOwnerFails(HuntTimeline.Phase phase)
            throws Exception {
        try (var m = new FrostHunterSessionTest.Match(2, 1)) {
            var g = gates();
            ink.ziip.championshipscore.support.TestObjects.set(m.session, "gates", g);
            g.seal();
            if (phase != HuntTimeline.Phase.PEACE) m.hunt();
            if (phase == HuntTimeline.Phase.OVERTIME || phase == HuntTimeline.Phase.END) {
                g.openCenter();
                m.session.clock().synchronize(0);
                m.session.step();
            }
            if (phase == HuntTimeline.Phase.END) {
                m.session.clock().synchronize(0);
                m.session.step();
            }
            assertEquals(phase, m.session.clock().phase());
            doThrow(new IllegalStateException("cleanup")).doNothing().when(m.field).close();
            assertThrows(IllegalStateException.class, () -> m.session.onPostGameSettlement(false));
            restored();
            m.session.onClose();
            restored();
        }
    }

    @Test
    void failedPreparationRestoresBeforeReturningToTheSlot() throws Exception {
        try (var m = new FrostHunterSessionTest.Match(2, 1)) {
            when(m.map.getBorderCenter()).thenReturn(new Location(world, 0, 0, 0));
            when(m.map.gates(GateList.OUTER))
                    .thenReturn(
                            List.of(new BlockBox(new Vector(0, -10, 0), new Vector(4, -10, 0))));
            failAt = 3;
            assertThrows(IllegalStateException.class, m.session::prepareArena);
            restored();
            m.session.onClose();
            restored();
        }
    }

    @Test
    void partialCloseAndFailedRestoreAreRecoverableByNextSession() {
        var interrupted = gates();
        failAt = 3;
        assertThrows(IllegalStateException.class, interrupted::seal);
        assertEquals(Material.PACKED_ICE, blocks[3]);
        failAt = 0;
        assertThrows(IllegalStateException.class, interrupted::close);
        assertNotNull(journal);
        var next = gates();
        next.seal();
        next.openOuter();
        assertEquals(Material.AIR, blocks[0]);
        assertEquals(Material.PACKED_ICE, blocks[1]);
        next.openCenter();
        restored();
    }

    @Test
    void abortAfterPartialSealAlsoPreservesThirdPartyChanges() {
        var g = gates();
        failAt = 4;
        assertThrows(IllegalStateException.class, g::seal);
        blocks[3] = Material.GLASS;
        g.close();
        assertEquals(Material.GLASS, blocks[3]);
        assertEquals(Material.AIR, blocks[4]);
        assertEquals(Material.PACKED_ICE, blocks[1]);
        assertNull(journal);
    }
}

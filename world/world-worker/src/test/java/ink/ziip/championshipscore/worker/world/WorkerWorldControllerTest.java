package ink.ziip.championshipscore.worker.world;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;
import ink.ziip.championshipscore.worker.config.WorkerConfig;
import ink.ziip.championshipscore.worker.support.TestObjects;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class WorkerWorldControllerTest {
    @Test
    void prepareInvalidatesBeforeChangingBordersEvenIfSetupAborts() throws Exception {
        var config = mock(WorkerConfig.class);
        when(config.slotId()).thenReturn("minehunt");
        var controller = new WorkerWorldController(mock(Plugin.class), config);
        var slot = mock(ManagedWorldSlot.class);
        var active = mock(WorldTriad.class);
        when(slot.active()).thenReturn(active);
        TestObjects.set(controller, "slot", slot);
        var manifest = mock(MatchManifest.class);
        when(manifest.slotId()).thenReturn("bingo");
        assertNull(controller.prepare(manifest));
        verify(slot, never()).markUsed(any());
        when(manifest.slotId()).thenReturn("minehunt");
        var spec = WorldBorderSpec.defaults(GameType.MINEHUNT);
        when(manifest.worldBorder()).thenReturn(spec);
        doThrow(new IllegalStateException()).when(slot).configure(spec);
        assertThrows(IllegalStateException.class, () -> controller.prepare(manifest));
        var order = inOrder(slot);
        order.verify(slot).markUsed(active);
        order.verify(slot).configure(spec);
    }
}

package ink.ziip.championshipscore.worker.session;

import static ink.ziip.championshipscore.worker.support.TestObjects.set;

import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.worker.routing.WorkerArrivals;
import ink.ziip.championshipscore.worker.world.WorkerWorldController;

import org.bukkit.World;
import org.bukkit.entity.Player;

final class ProgressPlacement {
    static void install(WorkerMatchSession session, Player player, World world) throws Exception {
        var arrivals = mock(WorkerArrivals.class);
        var controller = mock(WorkerWorldController.class);
        var triad = mock(WorldTriad.class);
        when(triad.contains(world)).thenReturn(true);
        when(controller.triad()).thenReturn(triad);
        when(arrivals.placed(same(player), same(session.participant(player.getUniqueId()))))
                .thenReturn(true);
        set(session, "worlds", controller);
        set(session, "arrivals", arrivals);
    }
}

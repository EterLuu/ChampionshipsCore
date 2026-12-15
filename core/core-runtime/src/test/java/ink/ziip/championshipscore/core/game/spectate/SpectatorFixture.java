package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

import java.util.UUID;

public final class SpectatorFixture {
    private final SpectatorRouting routes;

    public SpectatorFixture(SpectatorManager manager) {
        routes = manager.routes();
    }

    public void put(UUID id, ArenaSlot<?> area) {
        routes.assign(id, area);
    }

    public void clear() {
        routes.reset();
    }

    public void remove(UUID id) {
        routes.unassign(id, routes.area(id));
    }

    public static void assign(GameManager manager, UUID id, ArenaSlot<?> area) {
        manager.getSpectatorManager().routes().assign(id, area);
    }
}

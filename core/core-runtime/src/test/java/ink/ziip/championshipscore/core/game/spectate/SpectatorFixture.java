package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.manager.GameManager;

import java.util.UUID;

public final class SpectatorFixture {
    private final SpectatorRouting routes;

    public SpectatorFixture(SpectatorManager manager) {
        routes = manager.routes();
    }

    public void put(UUID id, BaseGameInstance area) {
        routes.assign(id, area);
    }

    public void clear() {
        routes.reset();
    }

    public void remove(UUID id) {
        routes.unassign(id, routes.area(id));
    }

    public static void assign(GameManager manager, UUID id, BaseGameInstance area) {
        manager.getSpectatorManager().routes().assign(id, area);
    }
}

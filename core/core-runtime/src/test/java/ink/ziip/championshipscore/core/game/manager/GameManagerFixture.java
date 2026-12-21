package ink.ziip.championshipscore.core.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.set;

import ink.ziip.championshipscore.core.RuntimePlugin;

public final class GameManagerFixture {
    private GameManagerFixture() {}

    public static void initialize(GameManager games) throws ReflectiveOperationException {
        ink.ziip.championshipscore.support.TestObjects.field(GameManager.class, "participants")
                .set(games, new ParticipantRegistry());
        set(
                games,
                "spectatorManager",
                new ink.ziip.championshipscore.core.game.spectate.SpectatorManager(null, games));
        set(games, "admission", new GameAdmission(games));
        set(games, "remoteWorlds", new RemoteWorldSlots(null, games));
    }

    /** These test managers are allocated without a constructor and never install games. */
    public static java.util.Map<
                    ink.ziip.championshipscore.spi.game.GameTypeEnum,
                    ink.ziip.championshipscore.core.game.slot.ArenaSlotManager<?, ?>>
            unusedRegistry(RuntimePlugin plugin) {
        throw new AssertionError("Use TestObjects.allocate for this test manager");
    }
}

package ink.ziip.championshipscore.api.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.set;

public final class GameManagerFixture {
    private GameManagerFixture() {}

    public static void initialize(GameManager games) throws ReflectiveOperationException {
        ink.ziip.championshipscore.support.TestObjects.field(GameManager.class, "participants")
                .set(games, new ParticipantRegistry());
        set(
                games,
                "spectatorManager",
                new ink.ziip.championshipscore.api.game.spectate.SpectatorManager(null, games));
        set(games, "admission", new GameAdmission(games));
        set(games, "remoteBingo", new RemoteBingoSlots(null, games));
    }
}

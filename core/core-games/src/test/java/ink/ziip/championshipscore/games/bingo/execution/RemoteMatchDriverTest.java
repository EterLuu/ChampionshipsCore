package ink.ziip.championshipscore.games.bingo.execution;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Server;
import org.junit.jupiter.api.Test;

import java.util.*;

class RemoteMatchDriverTest {
    @Test
    void constructionReservationAndDisposalNeverRegisterLocalGameplay() throws Exception {
        var core = allocate(TestPlugin.class);
        set(
                core,
                "server",
                proxy(
                        Server.class,
                        (p, m, args) -> {
                            if (m.getName().equals("getScheduler")) return null;
                            throw new AssertionError("Unexpected server access: " + m.getName());
                        }));
        var id = UUID.randomUUID();
        var area = new RemoteBingoInstance(core, null, allocate(BingoConfig.class), id, 1);
        assertTrue(area.isRemoteExecution());
        var actors = new ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry();
        var viewer = UUID.randomUUID();
        assertTrue(actors.watch(viewer, area));
        assertFalse(actors.presenceOf(viewer).leaveOnDisconnect());
        assertThrows(IllegalStateException.class, area::preload);
        assertFalse(area.tryStartGame(List.of()));
        assertEquals(id, area.remoteDriver().matchId());
        for (String name :
                List.of(
                        "gameHandler",
                        "gameInstanceHandler",
                        "mapLifecycle",
                        "countdownBlockDisappearance",
                        "preload")) assertNull(field(area.getClass(), name).get(area), name);
        assertTrue(area.remoteDriver().reserve(List.of(), GameRunMode.DAILY));
        assertEquals(GameStageEnum.LOADING, area.getGameStageEnum());
        area.remoteDriver().abortFromRemote();
        area.dispose();
        area.dispose();
        assertTrue(area.isDisposed());
        assertTrue(area.currentRun().restoration().join());
    }
}

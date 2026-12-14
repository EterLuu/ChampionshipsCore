package ink.ziip.championshipscore.api.game.bingo.execution;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.config.BingoConfig;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.Server;
import org.junit.jupiter.api.Test;

import java.util.*;

class RemoteMatchDriverTest {
    @Test
    void constructionReservationAndDisposalNeverRegisterLocalGameplay() throws Exception {
        var core = allocate(ChampionshipsCore.class);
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
        var area =
                new RemoteBingoInstance(
                        core, core.getRemoteBingoManager(), allocate(BingoConfig.class), id, 1);
        assertTrue(area.isRemoteExecution());
        var actors = new ink.ziip.championshipscore.api.game.presence.ActorPresenceRegistry();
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

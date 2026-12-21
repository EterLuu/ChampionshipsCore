package ink.ziip.championshipscore.games.world.execution;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoSlot;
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
                            if (m.getName().equals("getScheduler")
                                    || m.getName().equals("getPlayer")) return null;
                            throw new AssertionError("Unexpected server access: " + m.getName());
                        }));
        var id = UUID.randomUUID();
        var area = new RemoteBingoSlot(core, null, new BingoConfig(core, "bingo"), id, 1);
        assertFalse(area.freezeMovementDuringCountdown());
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
                        "factory",
                        "activeSession",
                        "mapLifecycle",
                        "countdownBlockDisappearance",
                        "preload")) assertNull(field(area.getClass(), name).get(area), name);
        assertSame(area, area.venue().worker());
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var team =
                new ink.ziip.championshipscore.api.team.ChampionshipTeam(
                        1, "first", "red", "", Set.of(first, second), null) {};
        assertTrue(area.remoteDriver().reserve(List.of(team), GameRunMode.DAILY));
        assertEquals(Set.of(first, second), Set.copyOf(area.getParticipantUniqueIds()));
        area.removeRuntimePlayers(Set.of(first));
        assertEquals(List.of(second), area.getParticipantUniqueIds());
        assertEquals(List.of(team), area.getGameTeams());
        assertNull(area.activeSession());
        assertEquals(GameStageEnum.LOADING, area.getGameStageEnum());
        area.remoteDriver().abortFromRemote();
        area.dispose();
        area.dispose();
        assertTrue(area.isDisposed());
        assertTrue(area.currentRun().restoration().join());
    }
}

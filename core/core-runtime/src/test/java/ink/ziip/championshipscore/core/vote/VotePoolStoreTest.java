package ink.ziip.championshipscore.core.vote;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.EventStateStore.ActiveEvent;
import ink.ziip.championshipscore.core.event.EventStateStore.EventGame;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

class VotePoolStoreTest {
    @Test
    void fileRoundTripFiltersInvalidGamesAndDistinguishesAllFromNoOverride(@TempDir Path folder) {
        var plugin = mock(RuntimePlugin.class);
        when(plugin.paths()).thenReturn(PluginPaths.of(folder));
        var store = VotePoolStore.forPlugin(plugin);
        assertNull(store.load());
        store.saveRestricted(
                Arrays.asList(
                        null,
                        GameTypeEnum.TNTRun,
                        GameTypeEnum.MineHunt,
                        GameTypeEnum.SulfurSoccer,
                        GameTypeEnum.Bingo,
                        GameTypeEnum.TNTRun));
        assertEquals(
                new VotePoolOverride(true, List.of(GameTypeEnum.TNTRun, GameTypeEnum.Bingo)),
                VotePoolStore.forPlugin(plugin).load());
        store.saveAll();
        assertEquals(VotePoolOverride.ALL, new VotePoolStore(plugin).load());
        store.clear();
        assertNull(new VotePoolStore(plugin).load());
    }

    @Test
    void upgradesInheritOnlyAnUnarchivedEventAndExplicitAllSurvivesReload(@TempDir Path folder) {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.paths()).thenReturn(PluginPaths.of(folder));
        when(plugin.getDatabaseManager()).thenReturn(null);
        when(plugin.getGameManager().isGameEnabled(any())).thenReturn(true);
        when(plugin.getGameManager().isGameEnabled(GameTypeEnum.TNTRun)).thenReturn(false);
        var events = mock(EventStateStore.class);
        when(plugin.getEventStateStore()).thenReturn(events);
        when(plugin.getVotePoolStore()).thenReturn(null);
        var votes = new VoteManager(plugin, plugin.getRankManager());
        var games =
                List.of(
                                GameTypeEnum.LaserBox,
                                GameTypeEnum.TNTRun,
                                GameTypeEnum.Bingo,
                                GameTypeEnum.MineHunt,
                                GameTypeEnum.Dodgebolt)
                        .stream()
                        .map(game -> new EventGame(game, "", game.name()))
                        .toList();
        var event = new ActiveEvent("id", "cup", "Cup", false, games, List.of(1D));
        when(events.load()).thenReturn(event);
        assertEquals(List.of(GameTypeEnum.LaserBox, GameTypeEnum.Bingo), votes.ballotPoolGames());
        var pool = new VotePoolStore(plugin);
        pool.saveAll();
        var restarted = new VotePoolStore(plugin);
        when(plugin.getVotePoolStore()).thenReturn(restarted);
        assertEquals(17, votes.ballotPoolGames().size());
        restarted.clear();
        assertEquals(List.of(GameTypeEnum.LaserBox, GameTypeEnum.Bingo), votes.ballotPoolGames());
        when(events.load())
                .thenReturn(new ActiveEvent("id", "cup", "Cup", true, games, List.of(1D)));
        assertEquals(17, votes.ballotPoolGames().size());
    }
}

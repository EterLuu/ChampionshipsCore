package ink.ziip.championshipscore.core.command.admin.vote;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.database.DatabaseManager;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.EventStateStore.ActiveEvent;
import ink.ziip.championshipscore.core.event.EventStateStore.EventGame;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.core.vote.VotePoolOverride;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

@ExtendWith(ConfigurationStateExtension.class)
class AdminVotePoolSubCommandTest {
    private final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
    private final CommandSender sender = mock(CommandSender.class);
    private final Command command = mock(Command.class);
    private VotePoolStore store;
    private VoteManager votes;
    private AdminVotePoolSubCommand pool;

    @BeforeEach
    void prepare(@TempDir Path folder) throws Exception {
        MessageConfigurations.defaults();
        when(plugin.paths()).thenReturn(PluginPaths.of(folder));
        when(plugin.getDatabaseManager()).thenReturn(null);
        when(plugin.getGameManager().isGameEnabled(any())).thenReturn(true);
        store = new VotePoolStore(plugin);
        when(plugin.getVotePoolStore()).thenReturn(store);
        when(plugin.getEventStateStore()).thenReturn(mock(EventStateStore.class));
        votes = spy(new VoteManager(plugin, plugin.getRankManager()));
        when(plugin.getVoteManager()).thenReturn(votes);
        pool = new AdminVotePoolSubCommand(plugin);
    }

    private void runPool(String... args) {
        assertTrue(pool.onCommand(sender, command, "cc", args));
    }

    private List<String> complete(String... args) {
        return pool.onTabComplete(sender, command, "cc", args);
    }

    @Test
    void mutationsPreserveOrderAndRejectEmptyOrInvalidChanges() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            runPool("set", "tnt-run", "bingo", "TNTRun");
            runPool("add", "riptide-rush", "bingo");
            assertEquals(
                    List.of(GameTypeEnum.TNTRun, GameTypeEnum.Bingo, GameTypeEnum.RiptideRush),
                    votes.ballotPoolGames());
            runPool("remove", "bingo", "riptide");
            for (var invalid : List.of("minehunt", "dodgebolt", "sulfur-soccer", "unknown"))
                runPool("set", "bingo", invalid);
            runPool("remove", "tntrun");
            runPool("sync");
            assertEquals(List.of(GameTypeEnum.TNTRun), votes.ballotPoolGames());
            verify(votes, times(3)).ballotInputsChanged();

            var games =
                    List.of(
                            new EventGame(GameTypeEnum.LaserBox, "", "Laser"),
                            new EventGame(GameTypeEnum.Bingo, "", "Bingo"),
                            new EventGame(GameTypeEnum.SulfurSoccer, "", "Finale"));
            var event = new ActiveEvent("id", "cup", "Cup", false, games, List.of(1D));
            when(plugin.getEventStateStore().load()).thenReturn(event);
            runPool("sync");
            assertEquals(
                    List.of(GameTypeEnum.LaserBox, GameTypeEnum.Bingo), votes.ballotPoolGames());
            when(plugin.getGameManager().isGameEnabled(GameTypeEnum.Bingo)).thenReturn(false);
            assertEquals(List.of(GameTypeEnum.LaserBox), votes.ballotPoolGames());
            runPool();
            verify(sender).sendMessage(contains("games.yml"));
            verify(sender).sendMessage(contains("sulfursoccer"));
            runPool("all");
            assertEquals(VotePoolOverride.ALL, store.load());
            assertEquals(event, plugin.getEventStateStore().load());
            assertEquals(18, votes.ballotPoolGames().size());
            runPool("remove", "battlebox");
            assertTrue(store.load().restricted());
            assertEquals(17, store.load().games().size());
            assertFalse(store.load().games().contains(GameTypeEnum.BattleBox));
            assertFalse(store.load().games().contains(GameTypeEnum.Bingo));
            when(plugin.getEventStateStore().load())
                    .thenReturn(new ActiveEvent("id", "cup", "Cup", true, games, List.of(1D)));
            runPool("sync");
            verify(votes, times(6)).ballotInputsChanged();
        }
    }

    @Test
    void consecutiveMutationsReadPreviousWriteAndRefreshOnlyOnMainThread() {
        var database = mock(DatabaseManager.class);
        when(plugin.getDatabaseManager()).thenReturn(database);
        when(database.isInitialized()).thenReturn(true);
        when(plugin.isLoaded()).thenReturn(true);
        var writes = new ArrayDeque<Runnable>();
        var main = new ArrayDeque<Runnable>();
        when(database.query(any()))
                .thenAnswer(
                        call -> {
                            Supplier<VotePoolOverride> task = call.getArgument(0);
                            return CompletableFuture.supplyAsync(task, writes::add);
                        });
        when(plugin.getServer().getScheduler().runTask(eq(plugin), any(Runnable.class)))
                .thenAnswer(
                        call -> {
                            main.add(call.getArgument(1));
                            return null;
                        });
        runPool("set", "laserbox");
        runPool("add", "tntrun");
        assertNull(store.load());
        assertEquals(2, writes.size());
        writes.forEach(Runnable::run);
        assertEquals(List.of(GameTypeEnum.LaserBox, GameTypeEnum.TNTRun), store.load().games());
        verify(votes, never()).ballotInputsChanged();
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            main.forEach(Runnable::run);
        }
        verify(votes, times(2)).ballotInputsChanged();
    }

    @Test
    void completionUsesScoringGamesAndResolvesAliasesAlreadyEntered() {
        store.saveRestricted(List.of(GameTypeEnum.TNTRun, GameTypeEnum.Bingo));
        assertEquals(List.of("add", "all", "list", "remove", "set", "sync"), complete(""));
        assertEquals(19, complete("set", "").size());
        assertTrue(complete("set", "").contains("frosthunter"));
        assertFalse(complete("set", "tnt-run", "").contains("tntrun"));
        assertFalse(complete("set", "").contains("sulfursoccer"));
        assertFalse(complete("set", "").contains("minehunt"));
        assertFalse(complete("add", "").contains("bingo"));
        assertFalse(complete("add", "riptide-rush", "").contains("riptide"));
        assertEquals(List.of("bingo"), complete("remove", "tnt-run", ""));
        assertTrue(complete("all", "").isEmpty());
    }
}

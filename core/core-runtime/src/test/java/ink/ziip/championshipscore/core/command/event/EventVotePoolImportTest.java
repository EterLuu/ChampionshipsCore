package ink.ziip.championshipscore.core.command.event;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.VoteSubCommand;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.EventTeamImport;
import ink.ziip.championshipscore.core.event.WebEventApiClient;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.core.vote.VotePoolStore;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.stubbing.Answer;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.stream.Stream;

@ExtendWith(ConfigurationStateExtension.class)
class EventVotePoolImportTest {
    private static final List<GameTypeEnum> SCORING =
            List.of(
                    GameTypeEnum.TNTRun,
                    GameTypeEnum.HotyCodyDusky,
                    GameTypeEnum.BuildMart,
                    GameTypeEnum.RiptideRush,
                    GameTypeEnum.LaserBox,
                    GameTypeEnum.CraftingFeast,
                    GameTypeEnum.SkyBlockle,
                    GameTypeEnum.FrostbiteConquest);

    @Test
    void importAndLiveSyncReplaceTheBallotWithoutChangingEnabledGames(@TempDir Path folder)
            throws Exception {
        MessageConfigurations.defaults();
        CCConfig.TEAM_MAX_EVENT_ROSTER_MEMBERS = 16;
        var games =
                Stream.of(
                                "tnt-run",
                                "hoty-cody-dusky",
                                "build-mart",
                                "riptide-rush",
                                "laser-box",
                                "crafting-feast",
                                "sky-blockle",
                                "frostbite-conquest",
                                "sulfur-soccer")
                        .map(key -> new EventTeamImport.Game(key, null, key))
                        .toList();
        var event =
                new EventTeamImport.Event(
                        "id", "tcc", "TCC", "READY", games, Collections.nCopies(8, 1D));
        var member = new EventTeamImport.Member("Runner", UUID.randomUUID().toString());
        var imported =
                new EventTeamImport(
                        event,
                        List.of(
                                new EventTeamImport.Team(
                                        "Red", "red", "#B02E26", List.of(member))));
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.isLoaded()).thenReturn(true);
        when(plugin.paths()).thenReturn(PluginPaths.of(folder));
        when(plugin.getDatabaseManager()).thenReturn(null);
        var events = new EventStateStore(plugin);
        var pool = new VotePoolStore(plugin);
        when(plugin.getEventStateStore()).thenReturn(events);
        when(plugin.getVotePoolStore()).thenReturn(pool);
        when(plugin.getGameManager().isGameEnabled(any())).thenReturn(true);
        when(plugin.getScheduleManager().changeIdleEvent(any()))
                .thenAnswer(call -> call.getArgument(0, Supplier.class).get());
        when(plugin.getTeamManager().replaceFormalTeams(anyList(), anyBoolean()))
                .thenReturn(CompletableFuture.completedFuture(true));
        when(plugin.getTeamManager().importCoverage(anyList()))
                .thenReturn(new TeamManager.ImportCoverage(1, 0, List.of()));
        when(plugin.getRankManager().refreshFromDatabase())
                .thenReturn(CompletableFuture.completedFuture(null));
        var votes = spy(new VoteManager(plugin, plugin.getRankManager()));
        when(plugin.getVoteManager()).thenReturn(votes);
        var sender = mock(CommandSender.class);
        var command = mock(Command.class);
        try (var bukkit = mockStatic(Bukkit.class);
                var clients =
                        mockConstruction(
                                WebEventApiClient.class,
                                (client, context) -> {
                                    when(client.hasCredentials()).thenReturn(true);
                                    when(client.fetchTeamImport("test")).thenReturn(imported);
                                    when(client.fetchEventRoster("id")).thenReturn(imported);
                                })) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var scheduler = plugin.getServer().getScheduler();
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            Answer<Object> run =
                    call -> {
                        call.getArgument(1, Runnable.class).run();
                        return null;
                    };
            when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(run);
            when(scheduler.runTaskAsynchronously(eq(plugin), any(Runnable.class))).thenAnswer(run);
            for (boolean sync : List.of(false, true)) {
                pool.saveAll();
                var args = sync ? new String[0] : new String[] {"test", "--confirm"};
                new EventTeamImportSubCommand(plugin, sync).onCommand(sender, command, "cc", args);
                assertEquals(SCORING, pool.load().games());
                assertEquals(SCORING, votes.ballotPoolGames());
                assertEquals(9, events.load().games().size());
                assertTrue(
                        Arrays.stream(GameTypeEnum.values())
                                .allMatch(plugin.getGameManager()::isGameEnabled));
            }
            verify(votes, times(2)).ballotInputsChanged();
            verify(sender, times(2)).sendMessage(contains("sulfursoccer"));
            assertFalse(votes.canVoteFor(GameTypeEnum.SulfurSoccer));
            assertFalse(votes.canVoteFor(GameTypeEnum.BattleBox));
            var player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            votes.startVote();
            new VoteSubCommand(plugin)
                    .onCommand(player, command, "cc", new String[] {"parkourtag"});
            verify(player).sendMessage(MessageConfig.legacyText("event.vote.not-in-pool"));
            verify(player, never()).sendMessage(DailyMessages.VOTE_VOTE_FAILED_UNPUBLISHED);
            verify(plugin.getRankManager(), never()).getGameOrder(GameTypeEnum.ParkourTag);
            verify(plugin.getGameManager(), never()).getAreaManager(GameTypeEnum.ParkourTag);
        }
    }
}

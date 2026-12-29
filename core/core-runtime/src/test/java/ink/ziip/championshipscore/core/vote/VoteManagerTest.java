package ink.ziip.championshipscore.core.vote;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.admin.vote.AdminVotePoolSubCommand;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.PluginPaths;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions.VotingSettings;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.schedule.FormalEventMapResolver;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;
import ink.ziip.championshipscore.support.MessageConfigurations;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;

@org.junit.jupiter.api.extension.ExtendWith(ConfigurationStateExtension.class)
class VoteManagerTest {
    @Test
    void removingACastChoiceRefreshesOpenMenusAndPurgesTheVote(@TempDir Path directory)
            throws Exception {
        MessageConfigurations.defaults();
        try (var bukkit = mockStatic(Bukkit.class);
                var maps = mockStatic(FormalEventMapResolver.class);
                var messages = mockStatic(CoreMessages.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
            when(plugin.paths()).thenReturn(PluginPaths.of(directory));
            when(plugin.getDatabaseManager()).thenReturn(null);
            when(plugin.getGameManager().isGameEnabled(any())).thenReturn(true);
            when(plugin.getRankManager().getGameOrder(any())).thenReturn(-1);
            when(plugin.getTeamManager().getTeamList()).thenReturn(List.of());
            when(plugin.getConfigurationManager().introductions().voting())
                    .thenReturn(VotingSettings.DEFAULT);
            maps.when(() -> FormalEventMapResolver.hasCapacity(eq(plugin), any(), anyCollection()))
                    .thenReturn(true);
            var store = new VotePoolStore(plugin);
            when(plugin.getVotePoolStore()).thenReturn(store);
            store.saveRestricted(List.of(GameTypeEnum.LaserBox, GameTypeEnum.Bingo));
            var manager = new VoteManager(plugin, plugin.getRankManager());
            when(plugin.getVoteManager()).thenReturn(manager);
            var menu = mock(VoteMenu.class);
            set(manager, "voteMenu", menu);
            var player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            manager.startVote();
            assertTrue(manager.vote(player, GameTypeEnum.LaserBox));
            assertEquals(1, manager.getTotalVoteCount());
            var updates = new java.util.ArrayDeque<Runnable>();
            when(plugin.getServer().getScheduler().runTask(eq(plugin), any(Runnable.class)))
                    .thenAnswer(
                            call -> {
                                updates.add(call.getArgument(1));
                                return mock(BukkitTask.class);
                            });
            var pool = new AdminVotePoolSubCommand(plugin);
            pool.onCommand(
                    mock(CommandSender.class),
                    mock(Command.class),
                    "cc",
                    new String[] {"remove", "laser-box"});
            assertEquals(1, updates.size());
            updates.remove().run();
            verify(menu, times(2)).refreshOpenMenus();
            assertEquals(List.of(GameTypeEnum.Bingo), manager.ballotPoolGames());
            assertFalse(manager.canVoteFor(GameTypeEnum.LaserBox));
            assertTrue(manager.canVoteFor(GameTypeEnum.Bingo));
            assertNull(manager.getPlayerVote(player));
            assertEquals(0, manager.getTotalVoteCount());
            pool.onCommand(
                    mock(CommandSender.class),
                    mock(Command.class),
                    "cc",
                    new String[] {"add", "laserbox"});
            updates.remove().run();
            assertTrue(manager.canVoteFor(GameTypeEnum.LaserBox));
            assertNull(manager.getPlayerVote(player));
        }
    }

    @Test
    void blindMaskIsInclusiveAndCanBeDisabled() throws Exception {
        var manager = new Fixture().vote;
        set(manager, "vote", true);
        set(manager, "settings", new VotingSettings(90, 15));
        set(manager, "timer", 16);
        assertFalse(manager.isBlindPhase());
        assertEquals("7", manager.displayedVotes(7));
        set(manager, "timer", 15);
        assertTrue(manager.isBlindPhase());
        assertEquals("?", LegacyText.plainText(manager.displayedVotes(7)));
        set(manager, "settings", new VotingSettings(90, 0));
        set(manager, "timer", 1);
        assertFalse(manager.isBlindPhase());
        assertEquals("7", manager.displayedVotes(7));
    }

    @Test
    void lockAtFiftyTicksAndRejectCancelledCallbacks() throws Exception {
        MessageConfigurations.defaults();
        try (var bukkit = mockStatic(Bukkit.class);
                var messages = mockStatic(CoreMessages.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
            when(plugin.getConfigurationManager().introductions().voting())
                    .thenReturn(new VotingSettings(5, 0));
            var scheduler = plugin.getServer().getScheduler();
            var callbacks = new java.util.ArrayDeque<Runnable>();
            var delays = new java.util.ArrayList<Long>();
            var handles = new java.util.ArrayList<BukkitTask>();
            when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong()))
                    .thenAnswer(
                            call -> {
                                callbacks.add(call.getArgument(1));
                                delays.add(call.getArgument(2));
                                var task = mock(BukkitTask.class);
                                handles.add(task);
                                return task;
                            });
            var ranks = mock(RankManager.class);
            var game = GameTypeEnum.AceRace;
            when(ranks.getGameOrder(game)).thenReturn(-1);
            var player = mock(org.bukkit.entity.Player.class);
            when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            when(plugin.getGameManager().isGameEnabled(game)).thenReturn(true);
            when(plugin.getGameManager().getAreaManager(game).getAreaNameList())
                    .thenReturn(List.of("test"));
            when(plugin.getGameManager()
                            .getAreaManager(game)
                            .getMapConfig("test")
                            .formalCapacity(1))
                    .thenReturn(FormalCapacity.UNLIMITED);
            when(plugin.getPrepareSessionManager().canStart(game, "test")).thenReturn(true);
            var team = mock(ChampionshipTeam.class);
            when(team.getMembers()).thenReturn(java.util.Set.of(java.util.UUID.randomUUID()));
            when(plugin.getTeamManager().getTeamList()).thenReturn(List.of(team, team));
            when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                    .thenReturn(List.of());
            var manager = new VoteManager(plugin, ranks);
            manager.startVote();
            assertTrue(manager.vote(player, game));
            assertEquals(1, manager.getTotalVoteCount());
            manager.endVote();
            assertFalse(manager.isVoting());
            assertTrue(manager.isRevealing());
            assertTrue(manager.hideCounts());
            assertEquals(game, manager.getPlayerVote(player));
            for (int i = 0; i < 7; i++) callbacks.remove().run();
            assertTrue(manager.isRevealing());
            assertEquals(List.of(4L, 4L, 5L, 6L, 7L, 9L, 11L, 4L), delays);
            callbacks.remove().run();
            assertFalse(manager.isVotingOrRevealing());
            assertEquals(0, manager.getTotalVoteCount());
            messages.verify(
                    () -> CoreMessages.sendTitleToAllPlayers(anyString(), anyString(), eq(60)));
            callbacks.remove().run();
            for (int i = 0; i < 3; i++) {
                manager.startVote();
                assertTrue(manager.vote(player, game));
                manager.endVote();
                assertTrue(manager.isRevealing());
                if (i == 0) manager.endVote();
                if (i == 1) manager.startVote();
                if (i == 2) manager.unload();
                verify(handles.getLast()).cancel();
                callbacks.remove().run();
                assertTrue(callbacks.isEmpty());
                assertEquals(i == 1, manager.isVoting());
                assertFalse(manager.isRevealing());
                manager.cancelVote();
            }
        }
    }

    @Test
    void allEnabledScoringGamesRemainVisibleWithoutPublishedMaps() throws Exception {
        var fixture = new Fixture();
        var games =
                List.of(GameTypeEnum.values()).stream().filter(fixture.vote::isBallotGame).toList();
        assertEquals(19, games.size());
        assertFalse(games.contains(GameTypeEnum.MineHunt));
        assertTrue(games.containsAll(List.of(GameTypeEnum.SkyWars, GameTypeEnum.SkyBlockle)));
        assertTrue(games.contains(GameTypeEnum.FrostbiteConquest));
        assertTrue(games.contains(GameTypeEnum.FrostHunter));
        assertTrue(games.contains(GameTypeEnum.IAmNotARobot));
        assertTrue(games.contains(GameTypeEnum.CraftingFeast));
        assertTrue(
                games.containsAll(
                        List.of(
                                GameTypeEnum.AceRace,
                                GameTypeEnum.RiptideRush,
                                GameTypeEnum.FrostbiteShowdown,
                                GameTypeEnum.LaserBox)));
        assertTrue(games.stream().noneMatch(FinaleGameRegistry::isRegistered));
        assertTrue(games.stream().noneMatch(fixture.vote::canVoteFor));
        assertFalse(fixture.vote.isBallotGame(null));
    }

    @Test
    void playedGamesStayVisibleAndDisabledGamesStayExcluded() throws Exception {
        var fixture = new Fixture();
        fixture.rank.played = GameTypeEnum.RiptideRush;
        fixture.games.enabled.remove(GameTypeEnum.BattleBox);
        assertTrue(fixture.vote.isBallotGame(GameTypeEnum.RiptideRush));
        assertFalse(fixture.vote.canVoteFor(GameTypeEnum.RiptideRush));
        assertFalse(fixture.vote.isBallotGame(GameTypeEnum.BattleBox));
    }

    private static final class Fixture {
        final TestPlugin plugin = allocate(TestPlugin.class);
        final EnabledGames games = allocate(EnabledGames.class);
        final PlayedRank rank = allocate(PlayedRank.class);
        final VoteManager vote = allocate(VoteManager.class);

        Fixture() throws Exception {
            games.enabled = EnumSet.allOf(GameTypeEnum.class);
            set(plugin, "gameManager", games);
            set(vote, "plugin", plugin);
            set(vote, "rankManager", rank);
        }
    }

    private static class EnabledGames extends GameManager {
        EnumSet<GameTypeEnum> enabled;

        EnabledGames() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        @Override
        public boolean isGameEnabled(GameTypeEnum game) {
            return enabled.contains(game);
        }

        @Override
        public ArenaSlotManager<?, ?> getAreaManager(GameTypeEnum game) {
            return null;
        }
    }

    private static class PlayedRank extends RankManager {
        GameTypeEnum played;

        PlayedRank() {
            super(null);
        }

        @Override
        public int getGameOrder(GameTypeEnum game) {
            return game == played ? 1 : -1;
        }
    }

    @Test
    void formalCapacityRequiresEnoughPairedCopiesOrPhysicalLanes() {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        for (var game :
                List.of(
                        GameTypeEnum.BattleBox,
                        GameTypeEnum.CraftingFeast,
                        GameTypeEnum.IAmNotARobot)) {
            var manager = plugin.getGameManager().getAreaManager(game);
            when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                    .thenReturn(List.of());
            when(manager.getAreaNameList()).thenReturn(List.of("small", "large"));
            when(plugin.getPrepareSessionManager().canStart(game, "small")).thenReturn(true);
            for (var map : List.of("small", "large")) {
                int capacity = map.equals("small") ? 1 : 5;
                when(manager.getMapConfig(map).formalCapacity(anyInt()))
                        .thenReturn(FormalCapacity.UNLIMITED);
                when(manager.getMapConfig(map).formalCapacity(anyList()))
                        .thenReturn(FormalCapacity.teams(capacity, "replication.count"));
                var slot = mock(ArenaSlot.class);
                when(slot.getGameStageEnum()).thenReturn(GameStageEnum.WAITING);
                when(slot.subArenaPolicy()).thenReturn(SubArenaPolicy.TEAM_LANE);
                when(slot.subArenaCount()).thenReturn(capacity);
                doAnswer(
                                call -> {
                                    if (((List<?>) call.getArgument(0)).size() < 5)
                                        throw new IllegalArgumentException();
                                    return null;
                                })
                        .when(slot)
                        .validateSubArenas(anyList(), eq(5));
                var other = mock(ArenaSlot.class);
                when(other.getGameStageEnum()).thenReturn(GameStageEnum.WAITING);
                when(other.getCopyIndex()).thenReturn(1);
                var third = mock(ArenaSlot.class);
                when(third.getGameStageEnum()).thenReturn(GameStageEnum.WAITING);
                when(third.getCopyIndex()).thenReturn(2);
                doReturn(
                                game.pairedCopies() && capacity > 1
                                        ? List.of(slot, other, third)
                                        : List.of(slot))
                        .when(manager)
                        .getMapInstances(map);
            }
            assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, 1));
            assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, 5));
            when(plugin.getPrepareSessionManager().canStart(game, "large")).thenReturn(true);
            assertTrue(FormalEventMapResolver.hasCapacity(plugin, game, 5));
        }
    }

    @Test
    void formalBotsAbstainWhenHumanTeamsParticipateAndVoteInAllBotEvents() throws Exception {
        MessageConfigurations.defaults();
        try (var bukkit = mockStatic(Bukkit.class);
                var messages = mockStatic(CoreMessages.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
            when(plugin.getConfigurationManager().introductions().voting())
                    .thenReturn(new VotingSettings(30, 0));
            var ranks = mock(RankManager.class);
            var game = GameTypeEnum.AceRace;
            when(ranks.getGameOrder(game)).thenReturn(-1);
            when(plugin.getGameManager().isGameEnabled(game)).thenReturn(true);
            when(plugin.getGameManager().getAreaManager(game).getAreaNameList())
                    .thenReturn(List.of("track"));
            when(plugin.getGameManager()
                            .getAreaManager(game)
                            .getMapConfig("track")
                            .formalCapacity(1))
                    .thenReturn(FormalCapacity.UNLIMITED);
            when(plugin.getPrepareSessionManager().canStart(game, "track")).thenReturn(true);
            when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                    .thenReturn(List.of());

            var humanId = java.util.UUID.randomUUID();
            var botId = java.util.UUID.randomUUID();
            var humanPlayer = mock(org.bukkit.entity.Player.class);
            var botPlayer = mock(org.bukkit.entity.Player.class);
            when(humanPlayer.getUniqueId()).thenReturn(humanId);
            when(botPlayer.getUniqueId()).thenReturn(botId);

            var humanTeam = mock(ChampionshipTeam.class);
            when(humanTeam.isBotTeam()).thenReturn(false);
            when(humanTeam.getMembers()).thenReturn(java.util.Set.of(humanId));

            var botTeam = mock(ChampionshipTeam.class);
            when(botTeam.isBotTeam()).thenReturn(true);
            when(botTeam.getMembers()).thenReturn(java.util.Set.of(botId));

            var botId2 = java.util.UUID.randomUUID();
            var botTeam2 = mock(ChampionshipTeam.class);
            when(botTeam2.isBotTeam()).thenReturn(true);
            when(botTeam2.getMembers()).thenReturn(java.util.Set.of(botId2));

            when(plugin.getTeamManager().getTeamByPlayer(humanPlayer)).thenReturn(humanTeam);
            when(plugin.getTeamManager().getTeamByPlayer(humanId)).thenReturn(humanTeam);
            when(plugin.getTeamManager().getTeamByPlayer(botPlayer)).thenReturn(botTeam);
            when(plugin.getTeamManager().getTeamByPlayer(botId)).thenReturn(botTeam);
            when(plugin.isFormalBot(botId)).thenReturn(true);
            when(plugin.isFormalBot(botId2)).thenReturn(true);

            // Mixed human + bot event: bots are excluded from turnout and rejected at ballot box.
            when(plugin.getTeamManager().getTeamList()).thenReturn(List.of(humanTeam, botTeam));
            var manager = new VoteManager(plugin, ranks);
            manager.startVote();
            assertEquals(1, manager.getEligibleVoterCount());
            assertFalse(manager.vote(botPlayer, game));
            assertTrue(manager.vote(humanPlayer, game));
            assertEquals(1, manager.getTotalVoteCount());
            manager.cancelVote();

            // Pure all-bot event (2 bot squads): bots are eligible voters and can cast normal
            // votes.
            when(plugin.getTeamManager().getTeamList()).thenReturn(List.of(botTeam, botTeam2));
            manager.startVote();
            assertEquals(2, manager.getEligibleVoterCount());
            assertTrue(manager.vote(botPlayer, game));
            assertEquals(1, manager.getTotalVoteCount());
            var scheduled = new java.util.ArrayDeque<Runnable>();
            var handle = mock(BukkitTask.class);
            when(plugin.getServer().getScheduler().runTask(eq(plugin), any(Runnable.class)))
                    .thenAnswer(
                            call -> {
                                scheduled.add(call.getArgument(1));
                                return handle;
                            });
            when(plugin.getTeamManager().getTeamList()).thenReturn(List.of(humanTeam, botTeam));
            when(plugin.getPrepareSessionManager().canStart(game, "track")).thenReturn(false);
            for (int i = 0; i < 10; i++) manager.ballotInputsChanged();
            assertEquals(1, scheduled.size());
            scheduled.remove().run();
            assertEquals(1, manager.getEligibleVoterCount());
            assertFalse(manager.canVoteFor(game));
            assertEquals(0, manager.getTotalVoteCount());
            assertNull(manager.getPlayerVote(botPlayer));
            manager.ballotInputsChanged();
            manager.cancelVote();
            verify(handle).cancel();
            clearInvocations(plugin.getPrepareSessionManager());
            scheduled.remove().run();
            verify(plugin.getPrepareSessionManager(), never()).canStart(any(), anyString());
        }
    }

    @Test
    void ballotBurstSharesOneRefreshAndOneCapacityCheck() throws Exception {
        MessageConfigurations.defaults();
        try (var bukkit = mockStatic(Bukkit.class);
                var messages = mockStatic(CoreMessages.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            messages.when(() -> CoreMessages.bossBarTime(anyLong())).thenReturn("0:30");
            var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
            when(plugin.getConfigurationManager().introductions().voting())
                    .thenReturn(new VotingSettings(30, 0));
            var scheduler = plugin.getServer().getScheduler();
            var refreshes = new java.util.ArrayList<Runnable>();
            var handle = mock(BukkitTask.class);
            when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), eq(4L)))
                    .thenAnswer(
                            call -> {
                                refreshes.add(call.getArgument(1));
                                return handle;
                            });
            var ranks = mock(RankManager.class);
            var game = GameTypeEnum.AceRace;
            when(ranks.getGameOrder(game)).thenReturn(-1);
            when(plugin.getGameManager().isGameEnabled(game)).thenReturn(true);
            when(plugin.getGameManager().getAreaManager(game).getAreaNameList())
                    .thenReturn(List.of("track"));
            when(plugin.getGameManager()
                            .getAreaManager(game)
                            .getMapConfig("track")
                            .formalCapacity(1))
                    .thenReturn(FormalCapacity.UNLIMITED);
            var prepare = plugin.getPrepareSessionManager();
            when(prepare.canStart(game, "track")).thenReturn(true);
            when(plugin.getConfigurationManager().getCCConfig().formalEventMaps(game))
                    .thenReturn(List.of());
            var player = mock(org.bukkit.entity.Player.class, RETURNS_DEEP_STUBS);
            when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            var team = mock(ChampionshipTeam.class);
            when(team.getMembers()).thenReturn(java.util.Set.of(java.util.UUID.randomUUID()));
            when(plugin.getTeamManager().getTeamList()).thenReturn(List.of(team, team));
            bukkit.when(() -> Bukkit.createBossBar(anyString(), any(), any()))
                    .thenReturn(mock(org.bukkit.boss.BossBar.class));

            var manager = new VoteManager(plugin, ranks);
            manager.startVote();
            // Sounds need a live registry, so nobody is online while the ballot opens or closes.
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
            clearInvocations(prepare);
            for (int i = 0; i < 500; i++) assertTrue(manager.vote(player, game));
            assertEquals(1, refreshes.size());
            verify(prepare, never()).canStart(any(), anyString());

            refreshes.getFirst().run();
            assertTrue(manager.vote(player, game));
            assertEquals(1, refreshes.size());

            // Closing the ballot drops the pending refresh and checks availability again.
            when(prepare.canStart(game, "track")).thenReturn(false);
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
            manager.endVote();
            verify(handle, never()).cancel();
            assertFalse(manager.isRevealing());
            assertFalse(manager.canVoteFor(game));
        }
    }

    @Test
    void offThreadBallotMutationsAreRejected() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            var manager = allocate(VoteManager.class);
            assertThrows(IllegalStateException.class, manager::startVote);
            assertThrows(IllegalStateException.class, manager::cancelVote);
            assertThrows(IllegalStateException.class, manager::endVote);
            assertThrows(IllegalStateException.class, manager::ballotInputsChanged);
            assertThrows(IllegalStateException.class, () -> manager.vote(null, GameTypeEnum.Bingo));
        }
    }
}

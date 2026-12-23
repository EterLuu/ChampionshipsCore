package ink.ziip.championshipscore.core.vote;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.config.manager.GameIntroductions.VotingSettings;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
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
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

@org.junit.jupiter.api.extension.ExtendWith(ConfigurationStateExtension.class)
class VoteManagerTest {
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
        assertEquals(18, games.size());
        assertFalse(games.contains(GameTypeEnum.MineHunt));
        assertTrue(games.containsAll(List.of(GameTypeEnum.SkyWars, GameTypeEnum.SkyBlockle)));
        assertTrue(games.contains(GameTypeEnum.FrostbiteConquest));
        assertTrue(games.contains(GameTypeEnum.IAmNotARobot));
        assertTrue(games.contains(GameTypeEnum.CraftingFeast));
        assertTrue(
                games.containsAll(
                        List.of(
                                GameTypeEnum.AceRace,
                                GameTypeEnum.RiptideRush,
                                GameTypeEnum.FrostbiteFrenzy,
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
                doReturn(game.pairedCopies() && capacity > 1 ? List.of(slot, other) : List.of(slot))
                        .when(manager)
                        .getMapInstances(map);
            }
            assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, 1));
            assertFalse(FormalEventMapResolver.hasCapacity(plugin, game, 5));
            when(plugin.getPrepareSessionManager().canStart(game, "large")).thenReturn(true);
            assertTrue(FormalEventMapResolver.hasCapacity(plugin, game, 5));
        }
    }
}

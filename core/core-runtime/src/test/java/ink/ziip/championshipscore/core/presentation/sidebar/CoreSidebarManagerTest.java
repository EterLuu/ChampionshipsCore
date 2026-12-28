package ink.ziip.championshipscore.core.presentation.sidebar;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.integration.papi.ChampionshipPlaceholder;
import ink.ziip.championshipscore.core.integration.papi.SchedulePlaceholder;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.SharedSidebar;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.BundledYaml;
import ink.ziip.championshipscore.support.TestPairedArena;
import ink.ziip.championshipscore.support.TestPlugin;

import net.kyori.adventure.text.Component;

import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

class CoreSidebarManagerTest {
    @Test
    void blindBoardRetainsTurnoutChoiceAndFooterForPlayersAndPreviewForAdmins() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var viewer = mock(org.bukkit.entity.Player.class);
        var id = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(id);
        when(plugin.getGameManager().presence().presenceOf(id))
                .thenReturn(new ActorPresenceRegistry().presenceOf(id));
        var vote = mock(VoteManager.class);
        when(plugin.getVoteManager()).thenReturn(vote);
        when(vote.isVotingOrRevealing()).thenReturn(true);
        when(vote.isBlindPhase()).thenReturn(true);
        when(vote.getRemainingSeconds()).thenReturn(15);
        when(vote.getTotalVoteCount()).thenReturn(14);
        when(vote.getEligibleVoterCount()).thenReturn(16);
        when(vote.getPlayerVote(viewer)).thenReturn(GameTypeEnum.AceRace);
        when(vote.topCandidates())
                .thenReturn(
                        List.of(
                                new VoteManager.Candidate(GameTypeEnum.AceRace, 8),
                                new VoteManager.Candidate(GameTypeEnum.BattleBox, 3),
                                new VoteManager.Candidate(GameTypeEnum.RiptideRush, 2),
                                new VoteManager.Candidate(GameTypeEnum.TNTRun, 1)));
        when(vote.displayedVotes(anyInt())).thenReturn(MessageConfig.legacyText("event.vote.mask"));
        var config =
                SidebarConfiguration.parse(
                        ink.ziip.championshipscore.support.BundledYaml.load("scoreboards.yml"));
        var sidebar = new CoreSidebarManager(plugin);
        var lines =
                sidebar.render(viewer, config).lines().stream()
                        .map(
                                net.kyori.adventure.text.serializer.plain
                                                .PlainTextComponentSerializer.plainText()
                                        ::serialize)
                        .toList();
        assertEquals(14, lines.size());
        assertTrue(lines.get(2).contains("封盘"));
        assertTrue(lines.get(3).contains("14/16"));
        assertTrue(lines.get(5).contains(GameTypeEnum.AceRace.toString()));
        assertTrue(lines.subList(8, 12).stream().allMatch(line -> line.contains("? 票")));
        assertTrue(lines.getLast().contains("HAMMER"));
        when(viewer.hasPermission(ink.ziip.championshipscore.core.ChampionshipPermissions.ADMIN))
                .thenReturn(true);
        assertTrue(
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(sidebar.render(viewer, config).lines().get(5))
                        .contains("观战预览"));
        verify(viewer, never()).getWorld();
    }

    @Test
    void nativeLobbyAgreesWithExternalExpansionsForRankedAndUnrankedPlayers() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var ranks = allocate(LobbyRanks.class);
        set(plugin, "rankManager", ranks);
        var sidebar = new CoreSidebarManager(plugin);
        var schedule = new SchedulePlaceholder(plugin);
        var championship = new ChampionshipPlaceholder(plugin);
        var id = UUID.randomUUID();
        var viewer =
                proxy(
                        org.bukkit.OfflinePlayer.class,
                        (p, m, a) -> m.getName().equals("getUniqueId") ? id : null);
        for (int rank : List.of(3, 0, Integer.MAX_VALUE)) {
            ranks.rank = rank;
            assertEquals(
                    java.util.Map.of(
                            "lobby.round-total", schedule.onRequest(viewer, "round_total"),
                            "lobby.round-max", schedule.onRequest(viewer, "round_max"),
                            "lobby.round-weight", schedule.onRequest(viewer, "round_points"),
                            "lobby.player-points", championship.onRequest(viewer, "player_points"),
                            "lobby.player-rank", championship.onRequest(viewer, "player_rank"),
                            "lobby.team-points",
                                    championship.onRequest(viewer, "player_team_points"),
                            "lobby.team-rank", championship.onRequest(viewer, "player_team_rank")),
                    sidebar.lobbyValues(id));
        }
    }

    private static final class LobbyRanks extends RankManager {
        private int rank;

        LobbyRanks() {
            super(null);
        }

        @Override
        public int getRound() {
            return 3;
        }

        @Override
        public int getTotalEventRounds() {
            return 6;
        }

        @Override
        public double getPointMultiple(int round) {
            return round * 0.5;
        }

        @Override
        public double getPlayerPoints(UUID id) {
            return 12.35;
        }

        @Override
        public double getPlayerTeamPoints(UUID id) {
            return 1234;
        }

        @Override
        public int getPlayerRank(UUID id) {
            return rank;
        }

        @Override
        public int getPlayerTeamRank(UUID id) {
            return rank == 3 ? 1 : rank;
        }
    }

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void eliminatedRosterMemberUsesTheSpectatorViewUntilRestored(GameTypeEnum game)
            throws Exception {
        var plugin = allocate(TestPlugin.class);
        var games = allocate(GameManager.class);
        set(plugin, "gameManager", games);
        var spectators = games.getSpectatorManager();
        set(spectators, "loaded", true);
        var area = allocate(TestPairedArena.class);
        set(area, "gameTypeEnum", game);
        UUID id = UUID.randomUUID();
        new ParticipantFixture(games).claim(area, id);
        var manager = new CoreSidebarManager(plugin);
        assertFalse(manager.gameView(id).spectator());
        games.presence().sideline(id, area, SidelineReason.ELIMINATED);
        assertSame(area, games.getBasePlayerArea(id));
        assertEquals(
                new CoreSidebarManager.GameView(area, true, SidelineReason.ELIMINATED),
                manager.gameView(id));

        games.presence().returnToField(id, area);
        assertEquals(new CoreSidebarManager.GameView(area, false, null), manager.gameView(id));
    }

    @Test
    void scoreBurstsShareOneSnapshotPerBatchAndYieldToFullRefresh() throws Exception {
        var plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.isEnabled()).thenReturn(true);
        var manager = new CoreSidebarManager(plugin);
        var sidebar = mock(SharedSidebar.class);
        set(manager, "sidebar", sidebar);
        set(
                manager,
                "configuration",
                SidebarConfiguration.parse(BundledYaml.load("scoreboards.yml")));
        when(sidebar.isShown(any())).thenReturn(true);
        var server = plugin.getServer();
        var scheduler = server.getScheduler();
        var task = mock(BukkitTask.class);
        var work = ArgumentCaptor.forClass(Runnable.class);
        when(scheduler.runTask(eq(plugin), work.capture())).thenReturn(task);
        var slot = mock(ArenaSlot.class, RETURNS_DEEP_STUBS);
        when(slot.getGameTypeEnum()).thenReturn(GameTypeEnum.TNTRun);
        when(slot.getGameConfig().getConfigName()).thenReturn("trial");
        when(slot.getGameStageEnum()).thenReturn(GameStageEnum.PROGRESS);
        when(slot.getRunMode()).thenReturn(GameRunMode.GAME);
        var players = List.of(mock(Player.class), mock(Player.class));
        for (Player player : players) {
            var id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            when(plugin.getServer().getPlayer(id)).thenReturn(player);
            when(plugin.getGameManager().presence().presenceOf(id).activeMatch()).thenReturn(slot);
            when(plugin.getTeamManager().getTeamByPlayer(player)).thenReturn(null);
        }
        doReturn(players).when(server).getOnlinePlayers();
        var first = players.getFirst().getUniqueId();
        when(slot.getPlayerPointsSnapshot()).thenReturn(Map.of(first, 12d));
        for (int i = 0; i < 60; i++) manager.invalidateScore(players.get(i % 2).getUniqueId());
        assertEquals(1, work.getAllValues().size());
        verifyNoInteractions(sidebar);
        work.getValue().run();
        verify(slot).getPlayerPointsSnapshot();
        for (Player player : players) verify(sidebar).render(eq(player), any(), any());
        verify(plugin.getServer(), never()).getOnlinePlayers();

        manager.invalidateScore(first);
        manager.invalidateAll();
        manager.invalidateScore(first);
        assertEquals(2, work.getAllValues().size());
        work.getValue().run();
        verify(slot, times(2)).getPlayerPointsSnapshot();
        verify(plugin.getServer()).getOnlinePlayers();

        manager.invalidateScore(first);
        var refresh = CoreSidebarManager.class.getDeclaredMethod("refreshAll");
        refresh.setAccessible(true);
        refresh.invoke(manager);
        verify(task).cancel();
        work.getValue().run();
        verify(slot, times(3)).getPlayerPointsSnapshot();
        manager.invalidateScore(first);
        manager.unload();
        verify(task, times(2)).cancel();
        work.getValue().run();
        verify(slot, times(3)).getPlayerPointsSnapshot();
    }

    @Test
    void repeatedInvalidationsShareOneScheduledRenderAndUnloadCancelsIt() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var manager = new CoreSidebarManager(plugin);
        var tasks = new ArrayList<Runnable>();
        var renders = new AtomicInteger();
        var cancelled = new AtomicInteger();
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            assertEquals("runTask", m.getName());
                            tasks.add((Runnable) a[1]);
                            return proxy(
                                    BukkitTask.class,
                                    (task, method, args) -> {
                                        if (method.getName().equals("cancel"))
                                            cancelled.incrementAndGet();
                                        return null;
                                    });
                        });
        set(
                plugin,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getScheduler")) return scheduler;
                            assertEquals("getOnlinePlayers", m.getName());
                            renders.incrementAndGet();
                            return List.of();
                        }));
        set(plugin, "isEnabled", true);
        set(manager, "sidebar", new SharedSidebar("test", Component.empty()));
        for (int i = 0; i < 9; i++) manager.invalidateAll();
        assertEquals(0, renders.get());
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();
        assertEquals(1, renders.get());
        manager.invalidateAll();
        manager.unload();
        assertEquals(1, cancelled.get());
        tasks.removeFirst().run();
        assertEquals(1, renders.get());
    }

    @Test
    void holderListKeepsOnePlayerPerLineAndFitsTheSidebar() {
        List<UUID> holders = IntStream.rangeClosed(1, 6).mapToObj(i -> new UUID(0, i)).toList();
        UUID viewer = holders.getLast();
        var rows =
                CoreSidebarManager.holderRows(
                        holders, viewer, 11, id -> "P" + id.getLeastSignificantBits());
        assertEquals(
                List.of(
                        "P6",
                        "P1",
                        "P2",
                        "P3",
                        MessageConfig.legacyText("games.HotyCodyDusky.items.more-holders", 2)),
                rows);
        assertEquals(
                List.of(MessageConfig.legacyText("games.HotyCodyDusky.items.more-holders", 6)),
                CoreSidebarManager.holderRows(holders, viewer, 15, UUID::toString));
        assertEquals(
                List.of(MessageConfig.legacyText("games.HotyCodyDusky.items.holders-none")),
                CoreSidebarManager.holderRows(List.of(), viewer, 12, UUID::toString));
    }

    @Test
    void selectsTopEightAndAppendsOutOfRangeViewerLikeBingo() {
        List<Integer> ranked = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);

        assertEquals(
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 10),
                CoreSidebarManager.selectRankingRows(ranked, 10));
        assertEquals(
                List.of(1, 2, 3, 4, 5, 6, 7, 8), CoreSidebarManager.selectRankingRows(ranked, 3));
    }
}

package ink.ziip.championshipscore.core.game.slot;

import static ink.ziip.championshipscore.spi.game.GameStageEnum.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.event.SingleGameEndEvent;
import ink.ziip.championshipscore.core.event.TeamGameEndEvent;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.flow.MultiBoutMatchFlow;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.*;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.plugin.*;
import org.bukkit.scheduler.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.*;

class ArenaSlotSessionLifecycleTest {
    private final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);
    private final ActorPresenceRegistry actors = new ActorPresenceRegistry();
    private final ScopedEventRouter router = new ScopedEventRouter(plugin, actors);
    private final UUID id = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final Map<EventPriority, EventExecutor> drops = new EnumMap<>(EventPriority.class);
    private final List<Runnable> callbacks = new ArrayList<>();
    private final List<Runnable> countdowns = new ArrayList<>();

    private static final class Session extends MultiTeamMatchSession<BaseGameConfig> {
        int total, local, annotated, staleTasks, loading;

        Session(SessionContext<BaseGameConfig> request) {
            super(request, new MultiBoutMatchFlow(index -> index == 1, index -> {}, 0));
        }

        @Override
        protected void onOpen() {
            phaseEvents(LOADING).on(PlayerDropItemEvent.class, e -> loading++);
            events.on(PlayerDropItemEvent.class, e -> total++)
                    .listen(
                            new Object() {
                                @EventHandler
                                public void drop(PlayerDropItemEvent ignored) {
                                    annotated++;
                                }
                            });
        }

        @Override
        public void prepareBout(int index) {
            countdownToBout(index, 0);
        }

        @Override
        protected void onProgress(int index) {
            phaseEvents(PROGRESS).on(PlayerDropItemEvent.class, e -> local++);
            laterInGame(2, () -> staleTasks++);
        }
    }

    private void fire() throws EventException {
        drops.get(EventPriority.NORMAL)
                .execute(router, new PlayerDropItemEvent(player, mock(Item.class)));
    }

    private PluginManager setup(MockedStatic<Bukkit> bukkit) {
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        var plugins = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        when(plugin.getServer().getPluginManager()).thenReturn(plugins);
        when(plugin.isLoaded()).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getGameManager().getEventRouter()).thenReturn(router);
        when(plugin.getGameManager().getSpectatorManager().routes().viewers(any()))
                .thenReturn(Set.of());
        when(plugin.getWorldManager().virtualization().acquire(any()))
                .thenAnswer(i -> ArenaLease.empty());
        when(player.getUniqueId()).thenReturn(id);
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        doAnswer(
                        i -> {
                            if (i.getArgument(0) == PlayerDropItemEvent.class)
                                assertNull(drops.put(i.getArgument(2), i.getArgument(3)));
                            return null;
                        })
                .when(plugins)
                .registerEvent(any(), same(router), any(), any(), eq(plugin), eq(false));
        var scheduler = plugin.getServer().getScheduler();
        when(scheduler.runTask(eq(plugin), any(Runnable.class)))
                .thenAnswer(
                        i -> {
                            callbacks.add(i.getArgument(1));
                            return mock(BukkitTask.class);
                        });
        when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong()))
                .thenAnswer(
                        i -> {
                            callbacks.add(i.getArgument(1));
                            return mock(BukkitTask.class);
                        });
        when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), anyLong(), anyLong()))
                .thenAnswer(
                        i -> {
                            countdowns.add(i.getArgument(1));
                            return mock(BukkitTask.class);
                        });
        return plugins;
    }

    @Test
    void duelAttributionSurvivesRosterChangeAndSlotRelease() throws Exception {
        var original = GameMessages.GAME_START_ACTION_BAR;
        try (var bukkit = mockStatic(Bukkit.class)) {
            GameMessages.GAME_START_ACTION_BAR = "start";
            var plugins = setup(bukkit);
            var config = mock(BaseGameConfig.class);
            when(config.runtimeWorldName()).thenReturn("duel");
            var slot =
                    new ArenaSlot<>(
                            plugin,
                            GameTypeEnum.ParkourTag,
                            config,
                            request ->
                                    new PairedMatchSession<BaseGameConfig>(request) {
                                        @Override
                                        public void prepareBout(int index) {
                                            countdownToBout(index, 0);
                                        }
                                    });
            var right = mock(ChampionshipTeam.class);
            var left = mock(ChampionshipTeam.class);
            UUID rival = UUID.randomUUID();
            when(right.getMembers()).thenReturn(Set.of(id));
            when(left.getMembers()).thenReturn(Set.of(rival));
            when(left.getId()).thenReturn(1);
            assertFalse(slot.tryStartGame(List.of(right)));
            assertFalse(slot.tryStartGame(right, right));
            assertTrue(slot.tryStartGame(right, left));
            var duel = slot.activeSession();
            callbacks.removeFirst().run();
            countdowns.removeFirst().run();
            when(left.getMembers()).thenReturn(Set.of());
            Map<UUID, ChampionshipTeam> opponents = new HashMap<>();
            duel.submitRecipients(Set.of(id, rival), opponents::put);
            assertEquals(Map.of(id, left, rival, right), opponents);
            duel.finishBout();
            var end = ArgumentCaptor.forClass(TeamGameEndEvent.class);
            verify(plugins).callEvent(end.capture());
            slot.completePostGame(false);
            assertTrue(duel.closed());
            assertSame(slot, end.getValue().getArenaSlot());
            assertSame(left, end.getValue().getLeftChampionshipTeam());
            assertSame(right, end.getValue().getRightChampionshipTeam());
            assertNull(slot.activeSession());
        } finally {
            GameMessages.GAME_START_ACTION_BAR = original;
        }
    }

    @Test
    void completionAbortAndReentryRetireOnlyTheirOwnHooksAndTasks() throws Exception {
        var original = GameMessages.GAME_START_ACTION_BAR;
        try (var bukkit = mockStatic(Bukkit.class)) {
            GameMessages.GAME_START_ACTION_BAR = "start";
            var plugins = setup(bukkit);
            var config = mock(BaseGameConfig.class);
            when(config.runtimeWorldName()).thenReturn("arena");
            var slot = new ArenaSlot<>(plugin, GameTypeEnum.AceRace, config, Session::new);
            var team = mock(ChampionshipTeam.class);
            when(team.getMembers()).thenReturn(Set.of(id));
            assertEquals(WAITING, slot.getGameStageEnum());
            assertNull(slot.activeSession());
            assertTrue(slot.notAreaPlayer(player));
            assertTrue(slot.tryStartGame(List.of(team)));
            actors.claim(slot, List.of(id), false);
            var first = (Session) slot.activeSession();
            assertEquals(LOADING, first.stage());
            var child = first.events().childScope();
            child.on(PlayerDropItemEvent.class, e -> child.close())
                    .on(PlayerDropItemEvent.class, e -> fail("Closed during dispatch"));
            fire();
            assertEquals(1, first.loading);
            assertFalse(child.active());
            assertTrue(actors.sideline(id, slot, SidelineReason.ELIMINATED));
            var manager = plugin.getGameManager();
            doReturn(slot).when(manager).getPlayerSpectatorStatus(id);
            var drop = new PlayerDropItemEvent(player, mock(Item.class));
            drops.get(EventPriority.LOWEST).execute(router, drop);
            assertTrue(drop.isCancelled());
            fire();
            assertEquals(1, first.total);
            assertTrue(actors.returnToField(id, slot));
            when(plugin.getGameManager().getPlayerSpectatorStatus(id)).thenReturn(null);
            callbacks.removeFirst().run();
            assertEquals(COUNTDOWN, slot.getGameStageEnum());
            fire();
            assertEquals(0, first.local);
            countdowns.removeFirst().run();
            assertEquals(PROGRESS, slot.getGameStageEnum());
            fire();
            assertEquals(1, first.local);
            first.finishBout();
            assertEquals(COUNTDOWN, first.stage());
            fire();
            assertEquals(1, first.local);
            countdowns.removeFirst().run();
            fire();
            assertEquals(2, first.local);
            assertEquals(5, first.total);
            assertEquals(5, first.annotated);
            assertEquals(1, first.loading);
            first.finishBout();
            assertEquals(END, slot.getGameStageEnum());
            verify(plugins).callEvent(isA(SingleGameEndEvent.class));
            slot.completePostGame(false);
            assertTrue(first.closed());
            assertNull(slot.activeSession());
            assertTrue(slot.getParticipantUniqueIds().isEmpty());
            assertEquals(WAITING, slot.getGameStageEnum());
            fire();
            assertEquals(5, first.total);
            assertTrue(slot.tryStartGame(List.of(team)));
            var second = (Session) slot.activeSession();
            assertNotSame(first, second);
            assertNotSame(first.run(), second.run());
            assertEquals(0, second.total);
            fire();
            assertEquals(1, second.total);
            assertEquals(5, first.total);
            first.close();
            assertSame(second, slot.activeSession());
            assertTrue(second.abortAndReset().join());
            assertTrue(second.closed());
            assertNull(slot.activeSession());
            assertEquals(WAITING, slot.getGameStageEnum());
            callbacks.forEach(Runnable::run);
            assertEquals(0, first.staleTasks);
            assertEquals(WAITING, slot.getGameStageEnum());
        } finally {
            GameMessages.GAME_START_ACTION_BAR = original;
        }
    }
}

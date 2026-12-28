package ink.ziip.championshipscore.games.decarnival.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.UUID;
import java.util.function.BooleanSupplier;

class DragonEggCarnivalRulesTest {
    @ParameterizedTest(name = "death {0} -> {1}s")
    @CsvSource({"1, 5", "2, 10", "3, 15", "6, 30", "12, 30"})
    void respawnDelayIncreasesByFiveSecondsAndCapsAtThirty(int deaths, int seconds) {
        var respawns = new DragonRespawns();
        var id = UUID.randomUUID();
        for (int i = 0; i < deaths; i++) respawns.begin(id, 1000);
        assertEquals(seconds, respawns.pending(id).secondsLeft(1000));
        assertEquals(seconds * 20L, respawns.pending(id).ticksLeft(1000));
    }

    @Test
    void platformMovePrecedesKitAndRejectedMoveDoesNotConsumeDeath() throws Exception {
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var area = mock(DragonEggCarnivalSession.class, CALLS_REAL_METHODS);
        var recovery = mock(RespawnAndSpectateTrait.class);
        var deaths = new DragonRespawns();
        set(area, "dragonRespawns", deaths);
        set(area, "respawns", recovery);
        doReturn(false, true).when(area).teleportPlayerToTeamPlatform(player);
        doNothing().when(area).ensureStartingKit(player);
        doAnswer(
                        call -> {
                            BooleanSupplier move = call.getArgument(1);
                            if (move.getAsBoolean()) call.<Runnable>getArgument(3).run();
                            return null;
                        })
                .when(recovery)
                .restore(eq(player), any(), eq(GameMode.SURVIVAL), any());
        var cooldown = deaths.begin(id, 0);
        area.returnToPlatform(player, cooldown);
        assertSame(cooldown, deaths.pending(id));
        verify(area, never()).ensureStartingKit(player);
        deaths.clear();
        area.returnToPlatform(player, null);
        var order = inOrder(area);
        order.verify(area, times(2)).teleportPlayerToTeamPlatform(player);
        order.verify(area).ensureStartingKit(player);
    }

    @Test
    void rejoinSelectsCentralWaitThenImmediateOfflineRelease() throws Exception {
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var area = mock(DragonEggCarnivalSession.class, CALLS_REAL_METHODS);
        var slot = mock(ink.ziip.championshipscore.core.game.slot.ArenaSlot.class);
        var plugin = mock(ink.ziip.championshipscore.core.RuntimePlugin.class, RETURNS_DEEP_STUBS);
        var respawns = mock(RespawnAndSpectateTrait.class);
        var deaths = new DragonRespawns();
        set(area, "plugin", plugin);
        set(area, "slot", slot);
        set(area, "respawns", respawns);
        set(area, "dragonRespawns", deaths);
        doReturn(ink.ziip.championshipscore.spi.game.GameStageEnum.PROGRESS).when(area).stage();
        var destination = new org.bukkit.Location(null, 0, 80, 0);
        doReturn(destination).when(area).getCentralCooldownLocation();
        when(slot.isCurrentParticipantConnection(0L, player)).thenReturn(true);
        var cooldown = deaths.begin(id, 100);
        doNothing().when(area).returnToPlatform(player, cooldown);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class);
                var clock =
                        mockStatic(
                                ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock
                                        .class)) {
            bukkit.when(() -> org.bukkit.Bukkit.getPlayer(id)).thenReturn(player);
            clock.when(
                            ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock
                                    ::currentTick)
                    .thenReturn(199L);
            area.handlePlayerJoin(player);
            verify(respawns).sideline(player, SidelineReason.RESPAWNING, destination);
            verify(area, never()).returnToPlatform(player, cooldown);
            clock.when(
                            ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock
                                    ::currentTick)
                    .thenReturn(201L);
            doAnswer(call -> deaths.consume(cooldown, 201))
                    .when(area)
                    .returnToPlatform(player, cooldown);
            area.handlePlayerJoin(player);
            verify(respawns).sideline(player, SidelineReason.RESPAWNING, null);
            verify(area).returnToPlatform(player, cooldown);
            assertNull(deaths.pending(id));
        }
    }

    @Test
    void reconnectUsesTheSameDeadlineAndCannotReleaseTwice() {
        var respawns = new DragonRespawns();
        var player = UUID.randomUUID();
        var first = respawns.begin(player, 1000);
        assertSame(first, respawns.pending(player));
        assertEquals(1, first.secondsLeft(1099));
        assertEquals(1, first.ticksLeft(1099));
        assertFalse(respawns.consume(first, 1099));
        assertTrue(respawns.consume(first, 1100));
        assertFalse(respawns.consume(first, 1101));
        assertNull(respawns.pending(player));
        var second = respawns.begin(player, 1101);
        assertEquals(10, second.secondsLeft(1101));
        assertFalse(respawns.consume(first, 20000));
        assertSame(second, respawns.pending(player));
    }

    @Test
    void identicalDeadlinesInAnotherRoundDoNotAcceptTheOldCallback() {
        var respawns = new DragonRespawns();
        var player = UUID.randomUUID();
        var old = respawns.begin(player, 0);
        respawns.clear();
        var next = respawns.begin(player, 0);
        assertEquals(old, next);
        assertFalse(respawns.consume(old, 5000));
        assertTrue(respawns.consume(next, 5000));
    }

    @Test
    void platformsMirrorTheVanillaArrivalPlatform() {
        assertEquals(100, DragonEggCarnivalSession.platformCenterX(true));
        assertEquals(-100, DragonEggCarnivalSession.platformCenterX(false));
    }

    @Test
    void victoryNeedsTwoOfTheThreeVanillaEndAdvancements() {
        // Advancement keys are matched against vanilla events; a typo silently prevents wins.
        assertEquals(2, GamesConfig.defaults().dragonEggCarnival().rules().advancementsToWin());
        assertEquals(
                java.util.Set.of("end/kill_dragon", "end/dragon_egg", "end/enter_end_gateway"),
                DragonEggCarnivalSession.VICTORY_ADVANCEMENTS);
    }

    @ParameterizedTest(name = "damage {0} -> {1} of {2} crosses {3}")
    @CsvSource({"0, 39.99, 200, 0", "39.99, 40, 200, 1", "35, 121, 200, 3"})
    void dragonPressureTriggersOncePerCumulativeTwentyPercent(
            double before, double after, double maxHealth, int thresholds) {
        assertEquals(
                thresholds,
                DragonEggCarnivalSession.crossedDragonDamageThresholds(before, after, maxHealth));
    }

    @Test
    void onlyVanillaAdvancementsReachVictory() {
        var area = mock(DragonEggCarnivalSession.class, RETURNS_DEEP_STUBS);
        var events = new DragonEggCarnivalEvents(area);
        var event =
                mock(org.bukkit.event.player.PlayerAdvancementDoneEvent.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getAdvancement().getKey())
                .thenReturn(
                        new org.bukkit.NamespacedKey("custom", "end/dragon_egg"),
                        org.bukkit.NamespacedKey.minecraft("end/dragon_egg"));
        events.onAdvancement(event);
        verify(area, never()).recordAdvancement(any(), any());
        events.onAdvancement(event);
        verify(area).recordAdvancement(player, "end/dragon_egg");
    }
}

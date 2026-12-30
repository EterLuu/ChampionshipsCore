package ink.ziip.championshipscore.platform.bukkit.minehunt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.minehunt.rules.MineHuntWinReason;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement.Elimination;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.CompletableFuture;

class MineHuntScatterTest {
    @Test
    void runnerRingFollowsResolvedCenterEvenWhenShiftedFromBorderCenter() {
        var rng = new Random(42);
        var settings = MineHuntSettings.defaults();
        int x = 1200 + 160, z = -900;
        for (int attempt = 0; attempt < 48; attempt++) {
            var p = MineHuntScatter.ring(rng, settings, x, z, 500, attempt % 4, 4, attempt);
            assertEquals(
                    settings.runnerRingRadius(),
                    Math.hypot(p.x() - x, p.z() - z),
                    settings.runnerRingJitter() + 1);
            var small = MineHuntScatter.ring(rng, settings, x, z, 30, 0, 1, attempt);
            assertTrue(Math.abs(small.x() - x) <= 30 && Math.abs(small.z() - z) <= 30);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"reconnect", "dragon", "death", "forfeit"})
    void runningDeadlinesTakePrecedenceAndPreparationDisconnectsDoNotCount(String event) {
        var runner = new UUID(0, 1);
        var hunter = new UUID(0, 2);
        try (var match = preparedMatch(runner, hunter)) {
            match.disconnected(hunter);
            match.start();
            match.disconnected(runner);
            match.disconnected(hunter);
            switch (event) {
                case "reconnect" -> {
                    var player = mock(Player.class);
                    when(player.getUniqueId()).thenReturn(hunter);
                    match.reconnected(player);
                }
                case "dragon" -> match.dragon();
                case "death" -> match.death(runner, hunter);
                case "forfeit" -> match.forfeit(hunter);
                default -> throw new AssertionError(event);
            }
            var settlement = match.stopDecision().orElseThrow();
            assertEquals(MineHuntWinReason.RUNNERS_ELIMINATED, settlement.reason());
            assertEquals(
                    Elimination.DISCONNECT_TIMEOUT, settlement.stats().get(runner).elimination());
            assertEquals(Elimination.NONE, settlement.stats().get(hunter).elimination());
        }
    }

    @Test
    void stopWithoutWinnerImmediatelyEndsGameplay() {
        try (var match = preparedMatch(UUID.randomUUID(), UUID.randomUUID())) {
            match.start();
            assertTrue(match.running());
            assertTrue(match.stopDecision().isEmpty());
            assertFalse(match.running());
            match.dragon();
            assertTrue(match.stopDecision().isEmpty());
        }
    }

    private MineHuntMatch preparedMatch(UUID runner, UUID hunter) {
        var plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
        when(plugin.namespace()).thenReturn("minehunt");
        when(plugin.getServer().getPlayer(any(UUID.class))).thenReturn(null);
        var host = mock(MineHuntMatch.Host.class);
        when(host.current()).thenReturn(true);
        var settings = new MineHuntSettings(0, 0, .3, .7, .15, 180, 24, 8, 20, 12);
        var rules = new MineHuntManifestPayload(settings, Set.of(runner), Set.of(hunter), Map.of());
        try (var scatter = mockConstruction(MineHuntScatter.class)) {
            var match = new MineHuntMatch(plugin, mock(WorldTriad.class), rules, host);
            when(scatter.constructed().getFirst().prepare())
                    .thenReturn(CompletableFuture.completedFuture(null));
            match.prepare().toCompletableFuture().join();
            return match;
        }
    }

    @Test
    void cancelledRedirectedAndStalePlacementsLeavePlayerUntouched() {
        var plugin = mock(Plugin.class, RETURNS_DEEP_STUBS);
        var world = mock(World.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.isOnline()).thenReturn(true);
        when(player.getHealth()).thenReturn(20d);
        when(plugin.getServer().getPlayer(id)).thenReturn(player);
        when(player.getWorld()).thenReturn(mock(World.class));
        var scatter = new MineHuntScatter(plugin, world, null, ignored -> true);
        assertFalse(scatter.finishPlacement(id, player, false));
        assertFalse(scatter.finishPlacement(id, player, true));
        when(player.getWorld()).thenReturn(world);
        when(plugin.getServer().getPlayer(id)).thenReturn(mock(Player.class));
        assertFalse(scatter.finishPlacement(id, player, true));
        verify(player, never()).getInventory();
        verify(player, never()).setGameMode(any());
        verify(player, never()).setHealth(anyDouble());
        assertNull(scatter.placedSpawn(id));
    }
}

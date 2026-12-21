package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoRidingTravel;

import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.ToIntFunction;

class BingoStatisticsTest {
    @Test
    void movementReadsOnlyAvailableCellsOfTheCurrentMountAndNoInventory() {
        var horse = Statistic.HORSE_ONE_CM;
        var boat = Statistic.BOAT_ONE_CM;
        var stats =
                new BingoStatistics(
                        List.of(
                                new BingoStatistics.Target(2, horse, null, null, 100),
                                new BingoStatistics.Target(4, boat, null, null, 100),
                                new BingoStatistics.Target(6, horse, null, null, 150),
                                new BingoStatistics.Target(8, Statistic.JUMP, null, null, 1)));
        var reads = new ArrayList<Statistic>();
        var rider =
                player(
                        args -> {
                            reads.add((Statistic) args[0]);
                            return 1000;
                        });
        var source = BingoRidingTravel.Source.VEHICLE;
        stats.prepare(rider);
        reads.clear();
        for (int i = 0; i < 100; i++) {
            assertTrue(
                    stats.riding(
                                    rider,
                                    Statistic.PIG_ONE_CM,
                                    1,
                                    source,
                                    ignored -> fail("unrelated cell"))
                            .isEmpty());
        }
        assertTrue(stats.riding(rider, horse, Double.NaN, source, ignored -> true).isEmpty());
        assertTrue(stats.riding(rider, horse, 50, source, cell -> false).isEmpty());
        assertTrue(reads.isEmpty());
        assertEquals(List.of(2), stats.riding(rider, horse, 50, source, cell -> cell == 2));
        assertEquals(List.of(horse), reads);
        reads.clear();
        assertEquals(List.of(2, 6), stats.riding(rider, horse, 50, source, cell -> true));
        assertEquals(List.of(horse), reads);
        var next = new BingoStatistics(stats.targets());
        next.prepare(rider);
        assertTrue(next.riding(rider, horse, 1, source, cell -> true).isEmpty());
    }

    @Test
    void pairedOresUseWideCountersAcrossReconnectAndEitherOrientation() {
        for (var type : List.of(Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE)) {
            var goal = new BingoStatistics.Target(4, Statistic.MINE_BLOCK, type, null, 3);
            var stats = new BingoStatistics(List.of(goal));
            int[] mined = {1_200_000_000, 1_200_000_000};
            var player = player(args -> mined[args[1] == Material.IRON_ORE ? 0 : 1]);
            assertFalse(stats.matches(player, goal));
            stats.prepare(player);
            mined[0]++;
            mined[1]++;
            stats.prepare(player);
            assertFalse(stats.matches(player, goal));
            mined[1]++;
            assertTrue(stats.matches(player, goal));
        }
    }

    private static Player player(ToIntFunction<Object[]> read) {
        UUID id = UUID.randomUUID();
        return (Player)
                Proxy.newProxyInstance(
                        Player.class.getClassLoader(),
                        new Class<?>[] {Player.class},
                        (proxy, method, args) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> id;
                                    case "getStatistic" -> read.applyAsInt(args);
                                    default -> throw new AssertionError(method.getName());
                                });
    }
}

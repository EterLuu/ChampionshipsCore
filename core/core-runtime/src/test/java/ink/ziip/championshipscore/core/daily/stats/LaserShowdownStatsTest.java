package ink.ziip.championshipscore.core.daily.stats;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.game.model.LaserEquipment;

import org.junit.jupiter.api.Test;

class LaserShowdownStatsTest {
    @Test
    void sumsCombatCountsAndChoosesFavoriteByLives() {
        var first = new LaserShowdownStats(1, 10, 20, 10, 0, 1, 2, 0, 0);
        var second = new LaserShowdownStats(1, 30, 80, 8, 0, 2, 0, 0, 1);
        var sum = first.merge(second);
        assertEquals(new LaserShowdownStats(2, 40, 100, 18, 0, 3, 2, 0, 1), sum);
        assertEquals(LaserEquipment.RIFLE, sum.favoriteGun());
        assertEquals(3, sum.lives(LaserEquipment.RIFLE));
        assertNull(LaserShowdownStats.EMPTY.favoriteGun());
    }
}

package ink.ziip.championshipscore.api.game.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import ink.ziip.championshipscore.api.game.laser.model.LaserGun;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.*;

public final class LaserScoreFixture {
    private LaserScoreFixture() {}

    public static void seed(LaserShowdownTeamArea area, Map<ChampionshipTeam, Integer> totals)
            throws ReflectiveOperationException {
        var scores = new LaserShowdownScores();
        totals.forEach(
                (team, count) -> {
                    UUID player = team.getMembers().iterator().next();
                    for (int i = 0; i < count; i++) scores.elimination(player, team);
                });
        set(area, "scores", scores);
    }

    public static void recordActivity(LaserShowdownTeamArea area, UUID player)
            throws ReflectiveOperationException {
        var scores =
                (LaserShowdownScores)
                        ink.ziip.championshipscore.support.TestObjects.field(
                                        area.getClass(), "scores")
                                .get(area);
        for (int i = 0; i < 20; i++) scores.hit(player, i < 12);
        scores.life(player, LaserGun.MACHINE);
        scores.life(player, LaserGun.MACHINE);
        scores.life(player, LaserGun.RIFLE);
    }
}

package ink.ziip.championshipscore.games.laser.presentation;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

/** A silent team-coloured burst; the killer's sound is the shared kill cue. */
public final class LaserKillFeedback {
    private static final Color HEADSHOT_COLOR = Color.fromRGB(0xFFD700);

    private LaserKillFeedback() {}

    public static void burst(Player victim, Color teamColor, boolean headshot) {
        Location neck = victim.getEyeLocation().subtract(0, 0.25, 0);
        dust(neck, teamColor, 24);
        dust(neck, headshot ? HEADSHOT_COLOR : Color.WHITE, 12);
    }

    private static void dust(Location at, Color color, int count) {
        at.getWorld()
                .spawnParticle(
                        Particle.DUST,
                        at,
                        count,
                        0.45,
                        0.45,
                        0.45,
                        0,
                        new Particle.DustOptions(color, 1.4F));
    }
}

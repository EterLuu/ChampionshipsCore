package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.prepare.step.ListStep;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** One bounded frame. Clip each axis-aligned edge before sampling it, even on region-sized maps. */
public final class StudioVisualizer {
    static final int LIMIT = 320;
    private static final int RANGE = 96;
    private static final Particle.DustOptions GREEN = dust(0x37ec88),
            CYAN = dust(0x36e6ff),
            GOLD = dust(0xffd343),
            ORANGE = dust(0xff8837),
            PURPLE = dust(0xc794ff);
    private final Player player;
    private final Vector eye;
    private int remaining = LIMIT;

    private StudioVisualizer(Player player) {
        this.player = player;
        eye = player.getLocation().toVector();
    }

    private static Particle.DustOptions dust(int rgb) {
        return new Particle.DustOptions(Color.fromRGB(rgb), 1.2f);
    }

    public static void render(PrepareSession session, Player player) {
        if (!session.visualizerEnabled() || !session.correctWorld(player)) return;
        var view = new StudioVisualizer(player);
        var config = session.getTarget().config();
        view.pillar(config.getSpectatorSpawnPoint(), CYAN);
        view.pillar(config.getIntroductionSpawnPoint(), GOLD);
        if (session.replication().supported()) view.box(session.replication().source(), GREEN);
        for (var step : session.getSteps()) {
            if (view.remaining <= 0) break;
            if (!session.applicable(step)) continue;
            String key = step.key();
            if (key.startsWith("spectator") && !key.equals("spectator_area")
                    || key.equals("introduction_spawn")) continue;
            try {
                if (step instanceof ListStep list) {
                    for (String raw : list.coordinates(session)) {
                        if (view.remaining <= 0) break;
                        var point = ConfiguredLocation.read(raw);
                        if (point != null) view.dot(point.toVector(), ORANGE);
                    }
                } else if (step.captureType() == StepCaptureType.STAND_AND_RUN
                        || key.equals("golden_display")) {
                    var point = StudioGeometry.point(config, key);
                    if (point != null) view.dot(point.toVector(), GOLD);
                } else if (step.captureType() == StepCaptureType.WE_SELECTION
                        || key.equals("countdown_block_disappearance")) {
                    var box = StudioGeometry.region(session, key);
                    boolean primary =
                            switch (key) {
                                case "hub", "area", "area_pos", "field", "boundary" -> true;
                                default -> false;
                            };
                    if (!primary || !session.replication().supported() || key.equals("hub"))
                        view.box(box, primary ? GREEN : PURPLE);
                }
            } catch (IllegalArgumentException invalid) {
                // An unfinished list must not suppress the remaining markers.
            }
        }
    }

    static void highlight(Player player, StudioRegion region) {
        new StudioVisualizer(player).box(region, GREEN);
    }

    private void pillar(Location point, Particle.DustOptions color) {
        if (point == null) return;
        var base = point.toVector();
        for (int i = 0; i < 6; i++) dot(base.clone().add(new Vector(0, i * 0.4, 0)), color);
        for (int i = 0; i < 12; i++) {
            double angle = i * Math.PI / 6;
            dot(
                    base.clone().add(new Vector(Math.cos(angle) * .8, .1, Math.sin(angle) * .8)),
                    color);
        }
    }

    private static double[] xyz(Vector v) {
        return new double[] {v.getX(), v.getY(), v.getZ()};
    }

    private void box(StudioRegion region, Particle.DustOptions color) {
        if (region == null) return;
        var low = xyz(region.min());
        var viewer = xyz(eye);
        var high = xyz(region.max().clone().add(new Vector(1, 1, 1)));
        for (int axis = 0; axis < 3; axis++) {
            for (int corner = 0; corner < 4; corner++) {
                var start = low.clone();
                int first = (axis + 1) % 3, second = (axis + 2) % 3;
                if ((corner & 1) != 0) start[first] = high[first];
                if ((corner & 2) != 0) start[second] = high[second];
                double from = Math.max(low[axis], viewer[axis] - RANGE);
                double to = Math.min(high[axis], viewer[axis] + RANGE);
                if (from > to) continue;
                int samples = Math.clamp((int) Math.ceil((to - from) / 2), 1, 10);
                for (int i = 0; i <= samples && remaining > 0; i++) {
                    start[axis] = from + i * (to - from) / samples;
                    dot(new Vector(start[0], start[1], start[2]), color);
                }
            }
        }
    }

    private void dot(Vector v, Particle.DustOptions color) {
        if (remaining == 0 || eye.distanceSquared(v) > RANGE * RANGE) return;
        remaining--;
        player.spawnParticle(Particle.DUST, v.getX(), v.getY(), v.getZ(), 1, 0, 0, 0, 0, color);
    }
}

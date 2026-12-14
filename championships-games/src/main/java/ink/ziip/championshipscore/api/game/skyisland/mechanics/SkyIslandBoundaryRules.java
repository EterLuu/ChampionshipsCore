package ink.ziip.championshipscore.api.game.skyisland.mechanics;

import java.util.ArrayList;
import java.util.List;

/** Remaining seconds are the only source of border position, warnings and phase changes. */
public final class SkyIslandBoundaryRules {
    public record Bounds(double radius, double bottom, double top) {
        public boolean outside(double distance, double y) {
            return distance >= radius || y < bottom || y > top;
        }

        Bounds towards(Bounds target, double fraction) {
            return new Bounds(
                    radius + (target.radius - radius) * fraction,
                    bottom + (target.bottom - bottom) * fraction,
                    top + (target.top - top) * fraction);
        }
    }

    private record Phase(int start, int end, Bounds from, Bounds to) {}

    public record Frame(
            Bounds bounds,
            boolean enabled,
            boolean begins,
            boolean stops,
            int remaining,
            int untilNext) {}

    private final Bounds initial;
    private final List<Phase> phases;

    public SkyIslandBoundaryRules(
            int top, int middle, int bottom, int radius, int duration, List<String> schedule) {
        if (top <= middle || bottom >= middle || radius <= 0 || schedule.isEmpty())
            throw new IllegalArgumentException("Invalid sky island boundary or empty shrink-time");
        initial = new Bounds(radius, bottom, top);
        Bounds previous = initial;
        int latestStart = duration;
        var result = new ArrayList<Phase>();
        for (String entry : schedule) {
            String[] parts = entry.split(":", -1);
            if (parts.length != 4)
                throw new IllegalArgumentException("Invalid shrink-time " + entry);
            int start = Integer.parseInt(parts[0]),
                    end = Integer.parseInt(parts[1]),
                    r = Integer.parseInt(parts[2]),
                    y = Integer.parseInt(parts[3]);
            if (start > latestStart
                    || end < 0
                    || end >= start
                    || r < 0
                    || r > previous.radius
                    || y < middle
                    || y > previous.top)
                throw new IllegalArgumentException("Invalid or overlapping shrink-time " + entry);
            // Close both sides at the center even on maps with asymmetric vertical bounds.
            Bounds target =
                    new Bounds(
                            r,
                            middle - (middle - bottom) * (y - middle) / (double) (top - middle),
                            y);
            result.add(new Phase(start, end, previous, target));
            previous = target;
            latestStart = end;
        }
        phases = List.copyOf(result);
    }

    public Frame at(int seconds) {
        var bounds = initial;
        boolean enabled = false, stops = false;
        int remaining = 0, untilNext = -1;
        boolean begins = false;
        for (Phase phase : phases) {
            if (seconds > phase.start) {
                untilNext = seconds - phase.start;
                break;
            }
            enabled = true;
            if (seconds > phase.end) {
                begins = seconds == phase.start;
                remaining = seconds - phase.end;
                bounds =
                        phase.from.towards(
                                phase.to,
                                (phase.start - seconds) / (double) (phase.start - phase.end));
                continue;
            }
            bounds = phase.to;
            stops = seconds == phase.end;
        }
        return new Frame(bounds, enabled, begins, stops && !begins, remaining, untilNext);
    }
}

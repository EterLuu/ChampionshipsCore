package ink.ziip.championshipscore.games.iamnotarobot.model;

import ink.ziip.championshipscore.core.config.location.ConfiguredLocation;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.ParkSurvey.Spot;

import org.bukkit.Material;

import java.util.*;
import java.util.function.Predicate;

/** One shuffled search for the whole match. Each advance tests at most one new sightline group. */
public final class ButtonHunt {
    private static final int SEPARATION = 14, FROM_SPAWN = 10;

    public enum Color {
        RED(Material.MANGROVE_BUTTON),
        ORANGE(Material.ACACIA_BUTTON),
        YELLOW(Material.BAMBOO_BUTTON),
        CYAN(Material.WARPED_BUTTON),
        PINK(Material.CHERRY_BUTTON),
        BLACK(Material.POLISHED_BLACKSTONE_BUTTON);

        public final Material material;

        Color(Material material) {
            this.material = material;
        }
    }

    public record Button(Color color, Spot spot) {}

    private enum Pass {
        STRICT,
        EXPOSED,
        ANY_FACE,
        ANY_DISTANCE
    }

    private final ParkSurvey survey;
    private final Predicate<Button> supported;
    private final List<Color> colors = new ArrayList<>(List.of(Color.values()));
    private final List<Spot> spots;
    private final List<Spot> accepted = new ArrayList<>();
    private final Set<Spot> near = new HashSet<>(),
            tested = new HashSet<>(),
            rejected = new HashSet<>();
    private Pass pass = Pass.STRICT;
    private int index;

    public ButtonHunt(
            ParkSurvey survey,
            List<ConfiguredLocation> spawns,
            Random random,
            Predicate<Button> supported) {
        this.survey = survey;
        this.supported = supported;
        Collections.shuffle(colors, random);
        spots = survey.candidates(random);
        for (var spot : spots) {
            for (var spawn : spawns) {
                double dx = spot.cell().x() + .5 - spawn.x(), dz = spot.cell().z() + .5 - spawn.z();
                if (dx * dx + dz * dz < FROM_SPAWN * FROM_SPAWN) near.add(spot);
            }
        }
        // With no walls, three buttons cannot meet the floor and ceiling limits.
        if (spots.stream().noneMatch(s -> s.normal().getModY() == 0 && !near.contains(s)))
            pass = Pass.ANY_FACE;
    }

    private boolean compatible(Spot a, Spot b) {
        if (pass == Pass.ANY_DISTANCE) return !a.cell().equals(b.cell());
        if (pass != Pass.ANY_FACE && a.normal() == b.normal() && a.normal().getModY() != 0)
            return false;
        double dx = a.cell().x() - b.cell().x(), dz = a.cell().z() - b.cell().z();
        return dx * dx + dz * dz >= SEPARATION * SEPARATION;
    }

    // Reconsider earlier pairs too: a single greedy first pick can block every valid triple.
    private List<Button> match(Spot last) {
        for (int i = 0; i < accepted.size(); i++) {
            Spot a = accepted.get(i);
            if (!compatible(a, last)) continue;
            for (int j = 0; j < i; j++) {
                Spot b = accepted.get(j);
                if (compatible(b, last) && compatible(a, b))
                    return List.of(
                            new Button(colors.get(0), b),
                            new Button(colors.get(1), a),
                            new Button(colors.get(2), last));
            }
        }
        return null;
    }

    public List<Button> advance() {
        if (index == spots.size()) {
            if (pass == Pass.ANY_DISTANCE)
                throw new IllegalStateException("No three reachable park buttons");
            pass = Pass.values()[pass.ordinal() + 1];
            accepted.clear();
            index = 0;
        }
        if (spots.isEmpty()) throw new IllegalStateException("No park button supports");
        Spot spot = spots.get(index++);
        if (rejected.contains(spot) || pass != Pass.ANY_DISTANCE && near.contains(spot))
            return null;
        if (tested.add(spot) && !survey.pressable(spot)) {
            rejected.add(spot);
            return null;
        }
        if (pass == Pass.STRICT && !survey.hidden(spot)) return null;
        var draw = match(spot);
        if (draw == null) {
            accepted.add(spot);
            return null;
        }
        for (var button : draw) {
            if (!supported.test(button)) {
                // All six buttons share the same support rules.
                rejected.add(button.spot());
                accepted.remove(button.spot());
                index--;
                return null;
            }
        }
        return draw;
    }
}

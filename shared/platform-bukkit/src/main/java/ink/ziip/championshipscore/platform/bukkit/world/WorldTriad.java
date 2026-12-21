package ink.ziip.championshipscore.platform.bukkit.world;

import ink.ziip.championshipscore.platform.bukkit.world.portal.PortalWorldSet;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import org.bukkit.World;

import java.util.*;

/** One immutable generation. World identity must survive delayed callbacks and proxy reconnects. */
public record WorldTriad(
        String base, long generation, long seed, World overworld, World nether, World end)
        implements PortalWorldSet {
    public static final List<World.Environment> ENVIRONMENTS =
            List.of(World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END);

    public WorldTriad {
        var names = names(base, generation);
        var dimensions = List.of(overworld, nether, end);
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            var world = dimensions.get(i);
            if (!world.getName().equals(names.get(i))
                    || world.getEnvironment() != ENVIRONMENTS.get(i)
                    || world.getSeed() != seed
                    || !ids.add(world.getUID()))
                throw new IllegalArgumentException("Invalid world generation: " + names);
        }
    }

    public static List<String> names(String base, long generation) {
        if (!base.matches("[a-z][a-z0-9_]{0,39}") || generation < 1)
            throw new IllegalArgumentException("Invalid world generation");
        String key = base + "_g" + generation;
        return List.of(key, key + "_nether", key + "_the_end");
    }

    public List<World> worlds() {
        return List.of(overworld, nether, end);
    }

    public boolean contains(World w) {
        return w == overworld || w == nether || w == end;
    }

    public Map<String, UUID> ids() {
        return Map.of(
                overworld.getName(),
                overworld.getUID(),
                nether.getName(),
                nether.getUID(),
                end.getName(),
                end.getUID());
    }

    public void borders(WorldBorderSpec spec) {
        int[] widths = {spec.overworldDiameter(), spec.netherDiameter(), spec.endDiameter()};
        for (int i = 0; i < 3; i++) {
            var border = worlds().get(i).getWorldBorder();
            border.setCenter(0, 0);
            border.setSize(widths[i]);
        }
    }
}

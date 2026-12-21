package ink.ziip.championshipscore.platform.bukkit.world.lifecycle;

import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

public record CleanGeneration(
        long generation, long seed, int overworldRadius, int netherRadius, int endRadius) {
    public CleanGeneration {
        if (generation < 1 || overworldRadius < 0 || netherRadius < 0 || endRadius < 0)
            throw new IllegalArgumentException("Invalid clean generation");
    }

    public WorldBorderSpec remaining(WorldBorderSpec spec) {
        return new WorldBorderSpec(
                spec.overworldDiameter(),
                spec.netherDiameter(),
                spec.endDiameter(),
                spec.overworldRadius() > overworldRadius ? spec.overworldRadius() : 0,
                spec.netherRadius() > netherRadius ? spec.netherRadius() : 0,
                spec.endRadius() > endRadius ? spec.endRadius() : 0);
    }

    public CleanGeneration warmed(WorldBorderSpec spec) {
        return new CleanGeneration(
                generation,
                seed,
                Math.max(overworldRadius, spec.overworldRadius()),
                Math.max(netherRadius, spec.netherRadius()),
                Math.max(endRadius, spec.endRadius()));
    }
}

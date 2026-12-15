package ink.ziip.championshipscore.core.game.venue;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;

import org.bukkit.Location;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * One bounded region. Cloning locations prevents geometry drift when consumers teleport players.
 */
public sealed class SingleArenaVenue implements VenueLayout
        permits MultiplexedTrackVenue, PairedCopyVenue, BingoVenue {
    private final List<Location> landings;
    private final Location spectator;
    private final Predicate<Location> bounds;

    public SingleArenaVenue(
            Collection<Location> spawns, Location spectator, Predicate<Location> bounds) {
        this.landings =
                Stream.concat(spawns.stream(), Stream.of(spectator))
                        .filter(Objects::nonNull)
                        .distinct()
                        .map(Location::clone)
                        .toList();
        this.spectator = spectator == null ? null : spectator.clone();
        this.bounds = Objects.requireNonNull(bounds);
    }

    public static SingleArenaVenue from(BaseGameConfig config) {
        return new SingleArenaVenue(
                Collections.singletonList(config.getGameSpawnPoint()),
                config.getSpectatorSpawnPoint(),
                at ->
                        at.getWorld() != null
                                && at.getWorld().getName().equals(config.runtimeWorldName())
                                && config.getAreaPos1() != null
                                && config.getAreaPos2() != null
                                && at.toVector()
                                        .isInAABB(config.getAreaPos1(), config.getAreaPos2()));
    }

    protected SingleArenaVenue(SingleArenaVenue source) {
        this(source.landings, source.spectator, source.bounds);
    }

    public SingleArenaVenue translated(Vector offset) {
        var delta = offset.clone();
        return new SingleArenaVenue(
                landings().stream().map(point -> point.add(delta)).toList(),
                spectator == null ? null : spectator().add(delta),
                at -> inside(at.clone().subtract(delta)));
    }

    public Location spectator() {
        return spectator == null ? null : spectator.clone();
    }

    public boolean inside(Location at) {
        return bounds.test(at);
    }

    public List<Location> landings() {
        return landings.stream().map(Location::clone).toList();
    }

    @Override
    public List<SingleArenaVenue> regions(List<Integer> active) {
        return List.of(this);
    }
}

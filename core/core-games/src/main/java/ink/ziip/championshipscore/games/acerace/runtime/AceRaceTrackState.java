package ink.ziip.championshipscore.games.acerace.runtime;

import ink.ziip.championshipscore.games.acerace.mechanics.AceRaceLaunchPads;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.jetbrains.annotations.NotNull;

import java.util.*;

/**
 * One racer's physical progress for the current lap. Finish order and times live in
 * AceRaceProgress.
 */
final class AceRaceTrackState {
    final Set<Integer> captured = new HashSet<>();
    private TrackFeatureContact contact;
    private Location lastMove;
    Location respawn;
    int fallY;
    private boolean inSpeedStation;

    AceRaceTrackState(Location start, int fallY) {
        reset(start, fallY, start);
    }

    void reset(Location start, int fallY, Location baseline) {
        captured.clear();
        contact = null;
        inSpeedStation = false;
        this.fallY = fallY;
        this.respawn = start == null ? null : start.clone();
        lastMove = baseline.clone();
    }

    Location move(Location current) {
        var previous = lastMove;
        lastMove = current.clone();
        return previous;
    }

    boolean enter(Block block) {
        var next = TrackFeatureContact.from(block);
        if (next.equals(contact)) return false;
        contact = next;
        return true;
    }

    /** Whether the racer is moving along one continuous strip rather than arriving on it. */
    boolean on(Material material) {
        return contact != null && contact.material() == material;
    }

    /** True once per visit to a speed station. */
    boolean enterSpeedStation(boolean inside) {
        boolean entered = inside && !inSpeedStation;
        inSpeedStation = inside;
        return entered;
    }

    void clearContact() {
        contact = null;
    }

    private record TrackFeatureContact(
            @NotNull UUID worldId, @NotNull Material material, int x, int y, int z) {
        private static @NotNull TrackFeatureContact from(@NotNull Block block) {
            Material material = block.getType();
            if (AceRaceLaunchPads.isLaunchPad(material)) {
                // Adjacent wool blocks form one pad. Keep it active until the player leaves the pad
                // so crossing a block boundary during takeoff cannot launch the player twice.
                return new TrackFeatureContact(block.getWorld().getUID(), material, 0, 0, 0);
            }
            return new TrackFeatureContact(
                    block.getWorld().getUID(), material, block.getX(), block.getY(), block.getZ());
        }
    }
}

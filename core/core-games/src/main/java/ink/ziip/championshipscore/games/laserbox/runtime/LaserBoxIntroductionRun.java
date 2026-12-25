package ink.ziip.championshipscore.games.laserbox.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-match allocation over the fixed LaserBox-world teaching sub-arenas. */
final class LaserBoxIntroductionRun implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final LaserBoxSession area;
    private final LaserBoxIntroductionSession arena;
    private final int lane;
    private final Map<UUID, Integer> connections = new HashMap<>();

    private boolean closed;

    LaserBoxIntroductionRun(
            RuntimePlugin plugin,
            LaserBoxSession area,
            LaserBoxIntroductionSession arena,
            int lane) {
        this.plugin = plugin;

        this.area = area;
        this.arena = arena;
        this.lane = lane;
    }

    int lane() {
        return lane;
    }

    boolean current() {
        return !closed
                && area.current()
                && plugin.isLoaded()
                && arena.ownedBy(area)
                && area.slot().isIntroductionPhase();
    }

    boolean admitted(Player player) {
        return current()
                && player.isOnline()
                && Bukkit.getPlayer(player.getUniqueId()) == player
                && area.contains(player.getUniqueId())
                && area.isIntroductionRosterParticipant(player);
    }

    ArrayList<Player> participants() {
        ArrayList<Player> result = new ArrayList<>();
        for (UUID uuid : area.participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !admitted(player)) {
                connections.remove(uuid);
                continue;
            }
            result.add(player);
        }
        return result;
    }

    boolean needsSpawn(Player player) {
        return !Integer.valueOf(player.getEntityId()).equals(connections.get(player.getUniqueId()));
    }

    void markSpawned(Player player) {
        connections.put(player.getUniqueId(), player.getEntityId());
    }

    Location respawn(UUID uuid) {
        return !closed && area.contains(uuid)
                ? arena.leastPopulatedSpawn(lane, uuid)
                : arena.spectatorSpawn();
    }

    boolean contains(Player player) {
        return !closed
                && area.contains(player.getUniqueId())
                && arena.contains(lane, player.getLocation());
    }

    void disconnected(UUID uuid) {
        connections.remove(uuid);
    }

    @Override
    public void close() {
        if (!closed) arena.release(area);
    }

    void retire() {
        closed = true;
        connections.clear();
    }
}

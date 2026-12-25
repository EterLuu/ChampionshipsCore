package ink.ziip.championshipscore.games.iamnotarobot.runtime;

import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;

import java.util.*;
import java.util.function.ToIntFunction;

/** Role changes are confined to the warehouse. Entry tracks and the team's roster stay fixed. */
final class WarehouseRoles {
    private List<UUID> present = List.of();
    private UUID substitute;

    boolean update(List<UUID> players, ToIntFunction<UUID> assigned) {
        if (players.equals(present)) return false;
        present = List.copyOf(players);
        substitute =
                !players.isEmpty()
                                && players.stream()
                                        .mapToInt(assigned)
                                        .noneMatch(WarehouseRoom::miner)
                        ? players.getFirst()
                        : null;
        return true;
    }

    int slot(UUID player, int assigned) {
        return player.equals(substitute) ? 1 : assigned;
    }
}

package ink.ziip.championshipscore.games.craftingfeast.runtime;

import java.util.UUID;

/**
 * Bukkit commits the inventory transaction after dispatch. Observe the result at the next action or
 * settlement, including multiple transactions within one tick.
 */
final class ShelfCredit {
    private UUID pending;
    private int before;
    private UUID preparer;

    void beforeAction(UUID actor, int matching) {
        resolve(matching);
        pending = actor;
        before = matching;
    }

    UUID resolve(int matching) {
        if (pending != null && matching > before) preparer = pending;
        if (matching == 0) preparer = null;
        pending = null;
        return preparer;
    }
}

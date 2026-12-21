package ink.ziip.championshipscore.worker.preparation;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The entity thread loans only missing recipes until quit or handoff. A reconnect is a new loan.
 */
public final class WorkerRecipeBook {
    private final Map<Player, Set<NamespacedKey>> granted =
            Collections.synchronizedMap(new IdentityHashMap<>());

    public void enter(Player connection, Set<NamespacedKey> recipes) {
        if (recipes.isEmpty() || granted.containsKey(connection)) return;
        var missing = new HashSet<>(recipes);
        missing.removeAll(connection.getDiscoveredRecipes());
        granted.put(connection, missing);
        if (!missing.isEmpty()) connection.discoverRecipes(missing);
    }

    public void leave(Player connection) {
        var missing = granted.remove(connection);
        if (missing != null && !missing.isEmpty()) connection.undiscoverRecipes(missing);
    }
}

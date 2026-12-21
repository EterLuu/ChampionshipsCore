package ink.ziip.championshipscore.platform.bukkit.bingo.objective;

import org.bukkit.advancement.Advancement;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Match-owned per-player targets. Called on the player's entity thread at each layout change. */
public final class BingoAdvancementBaselines {
    private final Map<UUID, Set<String>> targets = new ConcurrentHashMap<>();

    public void prepare(Player player, Collection<Advancement> objectives) {
        UUID id = player.getUniqueId();
        var previous = targets.getOrDefault(id, Set.of());
        var next = new HashSet<String>();
        for (var advancement : objectives) {
            String key = advancement.key().asString();
            if (!next.add(key) || previous.contains(key)) continue;
            var progress = player.getAdvancementProgress(advancement);
            for (String criterion : List.copyOf(progress.getAwardedCriteria())) {
                progress.revokeCriteria(criterion);
            }
        }
        targets.put(id, Set.copyOf(next));
    }
}

package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** Delayed arena-wide reveal pulse, keeping independent timers per blower. */
final class BasinHorn {
    private record PendingBlow(UUID blower, int arena, int due) {}

    private final IntFunction<List<LivingEntity>> participants;
    private final IntConsumer onArenaLocatorChanged;
    private final List<PendingBlow> pending = new ArrayList<>();
    private final Map<UUID, Integer> glowing = new HashMap<>();
    private final Map<Integer, Integer> arenaLocatorUntil = new HashMap<>();

    BasinHorn(IntFunction<List<LivingEntity>> participants, IntConsumer onArenaLocatorChanged) {
        this.participants = participants;
        this.onArenaLocatorChanged = onArenaLocatorChanged;
    }

    void blow(UUID id, int arena, int now) {
        boolean alreadyQueued =
                pending.stream().anyMatch(p -> p.arena() == arena && p.blower().equals(id));
        if (!alreadyQueued) pending.add(new PendingBlow(id, arena, now + 30));
    }

    void tick(int now) {
        glowing.values().removeIf(end -> end <= now);
        Set<Integer> changedArenas = new HashSet<>();
        arenaLocatorUntil
                .entrySet()
                .removeIf(
                        e -> {
                            if (e.getValue() > now) return false;
                            changedArenas.add(e.getKey());
                            return true;
                        });
        if (!pending.isEmpty()) {
            var groups = new HashMap<Integer, List<LivingEntity>>();
            for (var it = pending.iterator(); it.hasNext(); ) {
                PendingBlow pulse = it.next();
                if (now < pulse.due()) continue;
                int arena = pulse.arena();
                arenaLocatorUntil.merge(arena, now + 200, Math::max);
                changedArenas.add(arena);
                var group = groups.computeIfAbsent(arena, participants::apply);
                Location center =
                        group.stream()
                                .filter(e -> pulse.blower().equals(e.getUniqueId()))
                                .map(LivingEntity::getLocation)
                                .findFirst()
                                .orElse(null);
                if (center != null) {
                    for (var target : group) {
                        Location at = target.getLocation();
                        if (at.getWorld() != center.getWorld()
                                || center.distanceSquared(at) > 200 * 200) continue;
                        if (target.addPotionEffect(
                                new PotionEffect(PotionEffectType.GLOWING, 200, 0)))
                            glowing.put(target.getUniqueId(), now + 200);
                        if (target instanceof Player player) {
                            player.playSound(player, Sound.BLOCK_BEACON_POWER_SELECT, 1, 2);
                        }
                    }
                }
                it.remove();
            }
        }
        for (int arena : changedArenas) onArenaLocatorChanged.accept(arena);
    }

    boolean isArenaRevealed(int arena, int now) {
        return arenaLocatorUntil.getOrDefault(arena, 0) > now;
    }

    void forget(UUID id) {
        pending.removeIf(pulse -> pulse.blower().equals(id));
        if (glowing.remove(id) != null && Bukkit.getEntity(id) instanceof LivingEntity target) {
            var effect = target.getPotionEffect(PotionEffectType.GLOWING);
            if (effect != null
                    && effect.getAmplifier() == 0
                    && !effect.isInfinite()
                    && effect.getDuration() <= 200)
                target.removePotionEffect(PotionEffectType.GLOWING);
        }
    }

    void close() {
        pending.clear();
        arenaLocatorUntil.clear();
        for (UUID id : List.copyOf(glowing.keySet())) forget(id);
    }
}

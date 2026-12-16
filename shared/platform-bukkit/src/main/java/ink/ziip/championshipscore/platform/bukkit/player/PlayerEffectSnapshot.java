package ink.ziip.championshipscore.platform.bukkit.player;

import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.function.LongSupplier;

/** The clock keeps running while an editor or spectator temporarily replaces player effects. */
public final class PlayerEffectSnapshot {
    private final List<PotionEffect> effects;
    private final long capturedAt;
    private final LongSupplier ticks;

    public PlayerEffectSnapshot(Player player) {
        this(player, ServerTickClock::currentTick);
    }

    public PlayerEffectSnapshot(Player player, LongSupplier ticks) {
        this.ticks = ticks;
        capturedAt = ticks.getAsLong();
        effects = List.copyOf(player.getActivePotionEffects());
    }

    public void restore(Player player) {
        for (var effect : List.copyOf(player.getActivePotionEffects()))
            player.removePotionEffect(effect.getType());
        restoreCaptured(player, null);
    }

    /** Undo only the effect owned by a temporary mode. Other effects continue unchanged. */
    public void restore(Player player, PotionEffectType type) {
        player.removePotionEffect(type);
        restoreCaptured(player, type);
    }

    private void restoreCaptured(Player player, PotionEffectType type) {
        long elapsed = Math.max(0L, ticks.getAsLong() - capturedAt);
        for (var effect : effects) {
            if (type != null && !effect.getType().equals(type)) continue;
            int ticks = remaining(effect.getDuration(), elapsed);
            if (ticks == 0) continue;
            player.addPotionEffect(
                    new PotionEffect(
                            effect.getType(),
                            ticks,
                            effect.getAmplifier(),
                            effect.isAmbient(),
                            effect.hasParticles(),
                            effect.hasIcon()));
        }
    }

    static int remaining(int ticks, long elapsed) {
        if (ticks == PotionEffect.INFINITE_DURATION) return ticks;
        return elapsed >= ticks ? 0 : (int) (ticks - elapsed);
    }
}

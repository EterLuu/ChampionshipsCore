package ink.ziip.championshipscore.api.game.instance;

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

import java.util.List;

/** The clock keeps running while an editor or spectator temporarily replaces player effects. */
public final class PlayerEffectSnapshot {
    private final List<PotionEffect> effects;
    private final long capturedAt = System.nanoTime();

    public PlayerEffectSnapshot(Player player) {
        effects = List.copyOf(player.getActivePotionEffects());
    }

    public void restore(Player player) {
        for (var effect : List.copyOf(player.getActivePotionEffects()))
            player.removePotionEffect(effect.getType());
        long elapsed = Math.max(0L, (System.nanoTime() - capturedAt) / 50_000_000L);
        for (var effect : effects) {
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

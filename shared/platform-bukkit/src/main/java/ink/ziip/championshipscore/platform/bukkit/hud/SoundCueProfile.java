package ink.ziip.championshipscore.platform.bukkit.hud;

import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.LongSupplier;

/** Shared dynamics for short, non-gameplay cues. */
public final class SoundCueProfile {
    public static final float SPECTATOR_SCALE = 0.55f;
    private final Map<UUID, Long> lastMicro = new HashMap<>();
    private final LongSupplier clock;

    public SoundCueProfile() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    SoundCueProfile(LongSupplier clock) {
        this.clock = clock;
    }

    public record Cue(Sound sound, float volume, float pitch) {
        public void play(Player player) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    boolean allowMicro(UUID id) {
        long now = clock.getAsLong();
        Long previous = lastMicro.get(id);
        if (previous != null && now - previous < 800) return false;
        lastMicro.put(id, now);
        return true;
    }

    public void clear(UUID id) {
        lastMicro.remove(id);
    }

    public void clear() {
        lastMicro.clear();
    }

    public List<Cue> score(UUID id, double points, boolean team) {
        if (team || points > 60)
            return List.of(
                    new Cue(Sound.BLOCK_NOTE_BLOCK_CHIME, .30f, 1.14f),
                    new Cue(Sound.BLOCK_NOTE_BLOCK_CHIME, .32f, 1.32f));
        if (points > 10) return List.of(new Cue(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .24f, 1.22f));
        if (!allowMicro(id)) return List.of();
        return List.of(new Cue(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .16f, 1.28f));
    }

    public static Cue spectatorScore() {
        return new Cue(Sound.BLOCK_NOTE_BLOCK_CHIME, .32f * SPECTATOR_SCALE, 1.14f);
    }

    public static Cue step() {
        return new Cue(Sound.BLOCK_AMETHYST_BLOCK_CHIME, .24f, 1.18f);
    }

    public static Cue countdown(int seconds) {
        return switch (seconds) {
            case 0 -> new Cue(Sound.BLOCK_NOTE_BLOCK_PLING, .38f, 1.40f);
            case 1 -> new Cue(Sound.BLOCK_NOTE_BLOCK_PLING, .28f, 1.25f);
            default -> new Cue(Sound.BLOCK_NOTE_BLOCK_PLING, .28f, 1f + (5 - seconds) * .06f);
        };
    }

    public static Cue timer(int seconds) {
        return new Cue(Sound.BLOCK_NOTE_BLOCK_HAT, .18f, 1.12f + (5 - seconds) * .04f);
    }
}

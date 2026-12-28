package ink.ziip.championshipscore.platform.bukkit.hud;

import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.LongSupplier;

/** Shared dynamics for short, non-gameplay cues. */
public final class SoundCueProfile {
    public static final float SPECTATOR_SCALE = 0.55f;

    /** Earlier start-countdown seconds show their title silently. */
    public static final int COUNTDOWN_BEEPS = 3;

    /** Within one burst only a stronger cue can interrupt the previous one. */
    private static final long BURST_MS = 250;

    private final Map<UUID, Long> lastMicro = new HashMap<>();
    private final Map<UUID, ScoreCue> lastScore = new HashMap<>();
    private final LongSupplier clock;

    public SoundCueProfile() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    SoundCueProfile(LongSupplier clock) {
        this.clock = clock;
    }

    enum Priority {
        MICRO,
        PERSONAL,
        TEAM,
        KILL
    }

    private record ScoreCue(long at, Priority level) {}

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

    boolean claimScore(UUID id, Priority level) {
        long now = clock.getAsLong();
        var previous = lastScore.get(id);
        if (previous != null
                && now - previous.at() < BURST_MS
                && level.compareTo(previous.level()) <= 0) return false;
        if (level == Priority.MICRO && !allowMicro(id)) return false;
        lastScore.put(id, new ScoreCue(now, level));
        return true;
    }

    public void clear(UUID id) {
        lastMicro.remove(id);
        lastScore.remove(id);
    }

    public void clear() {
        lastMicro.clear();
        lastScore.clear();
    }

    public List<Cue> score(UUID id, double points, boolean team) {
        var level =
                team || points > 60
                        ? Priority.TEAM
                        : points > 10 ? Priority.PERSONAL : Priority.MICRO;
        if (!claimScore(id, level)) return List.of();
        if (level == Priority.TEAM)
            return List.of(
                    new Cue(Sound.BLOCK_NOTE_BLOCK_CHIME, .30f, 1.14f),
                    new Cue(Sound.BLOCK_NOTE_BLOCK_CHIME, .32f, 1.32f));
        if (level == Priority.PERSONAL)
            return List.of(new Cue(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .24f, 1.22f));
        return List.of(new Cue(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .16f, 1.28f));
    }

    /** One confirmation per kill. Play it before awarding points so it absorbs their sound. */
    public List<Cue> kill(UUID id) {
        return claimScore(id, Priority.KILL)
                ? List.of(new Cue(Sound.BLOCK_NOTE_BLOCK_BIT, .34f, 1.25f))
                : List.of();
    }

    public List<Cue> spectatorScore(UUID id) {
        return claimScore(id, Priority.PERSONAL)
                ? List.of(new Cue(Sound.BLOCK_NOTE_BLOCK_CHIME, .32f * SPECTATOR_SCALE, 1.14f))
                : List.of();
    }

    public static Cue step() {
        return new Cue(Sound.BLOCK_AMETHYST_BLOCK_CHIME, .24f, 1.18f);
    }

    /** Racing-style start: identical beeps, then one an octave higher on zero. */
    public static Cue countdown(int seconds) {
        return seconds > 0
                ? new Cue(Sound.BLOCK_NOTE_BLOCK_PLING, .28f, 1f)
                : new Cue(Sound.BLOCK_NOTE_BLOCK_PLING, .38f, 2f);
    }

    /** Steady tick for the closing seconds of a running timer. */
    public static Cue timer() {
        return new Cue(Sound.BLOCK_NOTE_BLOCK_HAT, .18f, 1.15f);
    }
}

package ink.ziip.championshipscore.platform.bukkit.hud;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import java.util.*;
import java.util.function.*;

/** Single-threaded HUD state. Stores components, never connections or render callbacks. */
public final class ActionBarCompositor {
    private static final long FRESH_MS = 1500, MERGE_MS = 1000, TTL_MS = 2200;
    private final Map<UUID, Slots> players = new HashMap<>();
    private final LongSupplier clock;

    private record Toast(
            String categoryKey,
            Double accumulatedAmount,
            Component pill,
            long createdAtMillis,
            long expiresAtMillis) {}

    private static final class Slots {
        Component ambientStatus = Component.empty();
        Component cue = Component.empty();
        long cueUntil;
        long updated;
        boolean passive;
        Toast activeToast;

        Component render(long now) {
            if (now - updated > FRESH_MS) ambientStatus = Component.empty();
            Component status = now < cueUntil ? cue : ambientStatus;
            if (activeToast == null) return status;
            if (now >= activeToast.expiresAtMillis) {
                activeToast = null;
                return status;
            }
            if (status.equals(Component.empty())) return activeToast.pill;
            return Component.empty()
                    .append(status)
                    .append(LegacyText.component("<subtle> │ "))
                    .append(activeToast.pill);
        }
    }

    public ActionBarCompositor() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    ActionBarCompositor(LongSupplier clock) {
        this.clock = clock;
    }

    /** A recent gameplay status has priority over passive viewer context. */
    public Component fallback(UUID id, Component status) {
        var slots = players.computeIfAbsent(id, ignored -> new Slots());
        long now = clock.getAsLong();
        if (!slots.passive
                && now - slots.updated <= FRESH_MS
                && !slots.ambientStatus.equals(Component.empty())) return null;
        slots.passive = true;
        slots.updated = now;
        slots.ambientStatus = status;
        return slots.render(now);
    }

    /**
     * Short-lived objective cue takes precedence over ambient messages and composes with toasts.
     */
    public Component cue(UUID id, Component cue) {
        var slots = players.computeIfAbsent(id, ignored -> new Slots());
        long now = clock.getAsLong();
        slots.cue = cue;
        slots.cueUntil = cue.equals(Component.empty()) ? 0 : now + FRESH_MS;
        return slots.render(now);
    }

    public Component ambient(UUID id, Component status) {
        Slots slots = players.computeIfAbsent(id, ignored -> new Slots());
        slots.passive = false;
        slots.ambientStatus = status;
        slots.updated = clock.getAsLong();
        return slots.render(slots.updated);
    }

    public Component pushToast(UUID id, String key, Component pill) {
        long now = clock.getAsLong();
        Slots slots = players.computeIfAbsent(id, ignored -> new Slots());
        slots.activeToast = new Toast(key, null, pill, now, now + TTL_MS);
        return slots.render(now);
    }

    public Component pushScoreToast(
            UUID id, String key, double delta, DoubleFunction<Component> render) {
        long now = clock.getAsLong();
        Slots slots = players.computeIfAbsent(id, ignored -> new Slots());
        Toast previous = slots.activeToast;
        if (previous != null
                && previous.accumulatedAmount != null
                && previous.categoryKey.equals(key)
                && now < previous.expiresAtMillis
                && now - previous.createdAtMillis <= MERGE_MS) delta += previous.accumulatedAmount;
        slots.activeToast = new Toast(key, delta, render.apply(delta), now, now + TTL_MS);
        return slots.render(now);
    }

    /** Only resend when an idle toast expires. Live status updates already do this lazily. */
    public void expire(BiConsumer<UUID, Component> send) {
        long now = clock.getAsLong();
        players.entrySet()
                .removeIf(
                        entry -> {
                            Slots slots = entry.getValue();
                            if (slots.activeToast != null) {
                                if (now < slots.activeToast.expiresAtMillis) return false;
                                send.accept(entry.getKey(), slots.render(now));
                            }
                            return now >= slots.cueUntil
                                    && (now - slots.updated > FRESH_MS
                                            || slots.ambientStatus.equals(Component.empty()));
                        });
    }

    public void clear(UUID id) {
        players.remove(id);
    }

    public void clear() {
        players.clear();
    }
}

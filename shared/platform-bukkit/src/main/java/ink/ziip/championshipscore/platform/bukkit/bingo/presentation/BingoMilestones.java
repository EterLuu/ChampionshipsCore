package ink.ziip.championshipscore.platform.bukkit.bingo.presentation;

import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;

import net.kyori.adventure.text.Component;

import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Consumer;

/** One instance per layout. Concurrent Folia observers share only the high-water marks. */
public final class BingoMilestones {
    private final Map<UUID, Map<Integer, Integer>> highest = new HashMap<>();

    public record Step(int cell, int done, int total, boolean distinct) {
        public Component render(Component template, Component task) {
            return ComponentTemplates.render(
                    template,
                    ComponentTemplates.arguments(
                            Map.of("task", task, "done", done, "total", total)));
        }

        public void play(Player player) {
            player.playSound(
                    player.getLocation(),
                    Sound.BLOCK_NOTE_BLOCK_CHIME,
                    distinct ? .20f : .18f,
                    1.24f);
        }
    }

    public Observer observe(UUID id, Consumer<Step> send) {
        return new Observer(id, send);
    }

    public final class Observer {
        private final UUID id;
        private final Consumer<Step> send;

        private Observer(UUID id, Consumer<Step> send) {
            this.id = id;
            this.send = send;
        }

        public boolean measure(int cell, int done, int total, boolean distinct) {
            boolean complete = done >= total;
            if (done > 0
                    && total >= (distinct ? 2 : 8)
                    && (distinct || 2L * done >= total)
                    && advance(id, cell, done, total, distinct)
                    && !complete) send.accept(new Step(cell, done, total, distinct));
            return complete;
        }
    }

    private synchronized boolean advance(UUID id, int cell, int done, int total, boolean distinct) {
        var cells = highest.computeIfAbsent(id, ignored -> new HashMap<>());
        int old = cells.getOrDefault(cell, 0);
        if (old >= done) return false;
        cells.put(cell, done);
        return distinct || 2L * old < total || (10L * old < 9L * total && 10L * done >= 9L * total);
    }
}

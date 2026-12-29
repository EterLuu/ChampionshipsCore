package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.FrostHunterRules;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frosthunter.mechanics.*;
import ink.ziip.championshipscore.games.frosthunter.model.HuntRound;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;

final class HuntSignals implements AutoCloseable {
    private static final class State {
        final ColdExposure exposure;
        final Location originalCompass;
        final boolean wasLocked;
        Location compass;
        String hint, last;
        long hintUntil, beat, lastBar;
        Heartbeat tier = Heartbeat.SILENT;

        State(Player player, FrostHunterRules rules) {
            originalCompass = player.getCompassTarget();
            wasLocked = player.isFreezeTickingLocked();
            exposure = new ColdExposure(rules.borderColdSeconds(), rules.upperFloorColdSeconds());
        }
    }

    private final Map<UUID, State> states = new HashMap<>();
    private final FrostHunterRules rules;
    private final HuntBorders borders;

    HuntSignals(FrostHunterRules rules, HuntBorders borders) {
        this.rules = rules;
        this.borders = borders;
    }

    void join(Player player) {
        states.computeIfAbsent(player.getUniqueId(), id -> new State(player, rules));
        player.lockFreezeTicks(true);
        overlay(player, 0);
    }

    void hint(Player player, String message, long now) {
        var state = states.get(player.getUniqueId());
        if (state == null) return;
        state.hint = message;
        state.hintUntil = now + 35;
    }

    static double nearest(Player viewer, List<Player> candidates) {
        double best = Double.POSITIVE_INFINITY;
        var origin = viewer.getLocation();
        for (var other : candidates)
            if (origin.getWorld() == other.getWorld())
                best = Math.min(best, origin.distanceSquared(other.getLocation()));
        return Math.sqrt(best);
    }

    private static void compass(Player viewer, List<Player> prey, State state) {
        double best = Double.POSITIVE_INFINITY;
        Location selected = state.originalCompass;
        var origin = viewer.getLocation();
        for (var p : prey)
            if (viewer.getWorld() == p.getWorld()) {
                var at = p.getLocation();
                double distance = origin.distanceSquared(at);
                if (distance < best) {
                    best = distance;
                    selected = at;
                }
            }
        if (selected != null
                && (state.compass == null
                        || state.compass.getWorld() != selected.getWorld()
                        || state.compass.getBlockX() != selected.getBlockX()
                        || state.compass.getBlockZ() != selected.getBlockZ())) {
            viewer.setCompassTarget(selected);
            state.compass = selected;
        }
    }

    void resetCold(Player p) {
        states.get(p.getUniqueId()).exposure.reset();
    }

    ColdExposure.Reading cold(Player p, long tick, double distance, boolean upper, boolean frozen) {
        return states.get(p.getUniqueId()).exposure.update(tick, distance, upper, frozen);
    }

    void display(
            Player p,
            HuntRound round,
            long tick,
            ColdExposure.Reading cold,
            double edge,
            List<Player> hunters,
            List<Player> prey) {
        var id = p.getUniqueId();
        var state = states.get(id);
        if (state == null) return;
        if (tick % 20 == 0 || state.compass == null) compass(p, prey, state);
        double distance = nearest(p, hunters);
        var tier = Heartbeat.at(distance);
        if (tier != state.tier) {
            state.tier = tier;
            state.beat = tick;
        }
        if (tier != Heartbeat.SILENT && tick >= state.beat) {
            p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, .8f, 1f);
            state.beat = tick + tier.periodTicks();
        }
        borders.warning(p, tier.warningDistance(edge));
        boolean frozen = round.frozen(id);
        overlay(p, frozen ? 1 : cold.progress());
        if (tick % 4 != 0) return;
        String bar;
        if (frozen) {
            int heat = (int) Math.ceil(round.heat(id));
            int fill = (int) Math.ceil(heat / 5.0);
            bar =
                    MessageConfig.codeText(
                            "games.FrostHunter.heat",
                            "▰".repeat(fill),
                            "▱".repeat(20 - fill),
                            heat);
        } else if (cold.source() != ColdExposure.Source.NONE) {
            int percent = (int) (cold.progress() * 100);
            bar =
                    cold.source() == ColdExposure.Source.BORDER
                            ? MessageConfig.codeText("games.FrostHunter.cold", percent)
                            : MessageConfig.codeText("games.FrostHunter.upper", percent);
        } else if (tick < state.hintUntil) bar = state.hint;
        else
            bar =
                    Double.isFinite(distance)
                            ? MessageConfig.codeText(
                                    "games.FrostHunter.distance", Math.round(distance))
                            : "";
        if (!bar.equals(state.last) || tick - state.lastBar >= 30) {
            CoreMessages.sendActionBar(p, bar);
            state.lastBar = tick;
            state.last = bar;
        }
    }

    void overlay(Player p, double fraction) {
        int ticks = (int) Math.round(p.getMaxFreezeTicks() * fraction);
        if (p.getFreezeTicks() != ticks) p.setFreezeTicks(ticks);
    }

    void clear(Player player) {
        State state = states.remove(player.getUniqueId());
        if (state == null) return;
        ResourceCleanup.run(
                () -> player.setFreezeTicks(0),
                () -> player.lockFreezeTicks(state.wasLocked),
                () -> {
                    if (state.originalCompass != null)
                        player.setCompassTarget(state.originalCompass);
                },
                () -> borders.warning(player, 0),
                () -> CoreMessages.sendActionBar(player, ""));
    }

    void forget(UUID id) {
        states.remove(id);
    }

    @Override
    public void close() {
        for (var id : List.copyOf(states.keySet())) {
            var p = Bukkit.getPlayer(id);
            if (p != null) clear(p);
        }
        states.clear();
    }
}

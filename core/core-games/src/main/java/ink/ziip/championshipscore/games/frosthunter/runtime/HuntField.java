package ink.ziip.championshipscore.games.frosthunter.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.frosthunter.mechanics.*;
import ink.ziip.championshipscore.games.frosthunter.model.*;
import ink.ziip.championshipscore.games.frosthunter.presentation.*;
import ink.ziip.championshipscore.platform.bukkit.lifecycle.ResourceCleanup;

import org.bukkit.*;
import org.bukkit.entity.Player;

import java.util.*;

/** Session-owned effects. No Player references survive the current tick. */
final class HuntField implements AutoCloseable {
    private final FrostHunterConfig map;
    private final Location center;
    private final double minY;
    private final HuntGates gates;
    final HuntBorders borders;
    final FrozenPlayers ice;
    final HuntOutlines outlines;
    final HuntSignals signals;
    private final BorderTimeline timeline;
    private BorderTimeline.Frame frame;
    private HuntFloorPlan plan;
    private final Set<UUID> equipped = new HashSet<>();
    private final Map<UUID, ColdExposure.Reading> readings = new HashMap<>();
    private HuntRing previousRing;
    private boolean previousShowdown;
    private boolean closed, overtime;

    HuntField(RuntimePlugin plugin, FrostHunterConfig map, HuntGates gates) {
        this.map = map;
        this.gates = gates;
        center = map.getBorderCenter();
        minY = map.getAreaPos1().getY();
        borders = new HuntBorders(center, map.getInitialSize());
        signals = new HuntSignals(map.games().frostHunter().rules(), borders);
        outlines = new HuntOutlines(plugin.getGlowingEntities());
        ice = new FrozenPlayers(plugin);
        timeline = new BorderTimeline(map.getInitialSize(), map.getBorderStages());
        frame =
                new BorderTimeline.Frame(
                        BorderTimeline.State.IDLE, map.getInitialSize(), map.getInitialSize(), 0);
    }

    void prepareMap() {
        plan = new HuntFloorPlan(map);
    }

    void equip(Player player, ChampionshipTeam team) {
        equipped.add(player.getUniqueId());
        signals.join(player);
        HuntItems.equip(player, team, plan.item());
        borders.apply(player, false);
    }

    void overtime(long tick, Collection<Player> players) {
        overtime = true;
        var rules = map.games().frostHunter().rules();
        frame = timeline.overtime(tick, rules.overtimeInset(), rules.overtimeShrinkSeconds());
        borders.update(tick, frame);
        for (var player : players) {
            var inv = player.getInventory();
            if (HuntItems.pick(inv.getItem(2))) inv.setItem(2, null);
            player.setCooldown(Material.DIAMOND_PICKAXE, 0);
        }
    }

    String borderStatus() {
        return switch (frame.state()) {
            case IDLE -> "";
            case WARNING ->
                    MessageConfig.codeText(
                            "games.FrostHunter.warning", Math.ceilDiv(frame.ticksLeft(), 20L));
            case SHRINKING ->
                    MessageConfig.codeText("games.FrostHunter.shrinking", Math.round(frame.size()));
        };
    }

    void advance(HuntRound round, HuntTimeline clock, Map<Integer, List<Player>> groups) {
        long tick = clock.tick();
        frame = timeline.update(tick, clock.remaining(), round.ring().order().size());
        borders.update(tick, frame);
        if (!gates.centerOpen() && clock.remaining() <= map.getCenterOpenRemaining())
            gates.openCenter();
        for (var players : groups.values())
            for (var p : players) {
                var id = p.getUniqueId();
                if (!round.alive(id) || !equipped.contains(id)) continue;
                if (p.getWorld() != center.getWorld()) {
                    signals.resetCold(p);
                    continue;
                }
                if (p.getY() < minY) {
                    round.environment(id);
                    continue;
                }
                double edge =
                        BorderTimeline.distance(
                                p.getX(), p.getZ(), center.getX(), center.getZ(), frame.size());
                var cold =
                        signals.cold(
                                p,
                                tick,
                                edge,
                                map.onUpperFloor(p.getY(), frame.size()),
                                round.frozen(id));
                if (cold.action() == ColdExposure.Action.ELIMINATE) {
                    round.environment(id);
                    continue;
                }
                if (cold.action() == ColdExposure.Action.FREEZE
                        && round.coldFreeze(id) == HuntRound.Action.FROZEN) freeze(p);
                if (round.frozen(id)) ice.follow(p);
                readings.put(id, cold);
            }
    }

    void render(HuntRound round, long tick, boolean showdown, Map<Integer, List<Player>> groups) {
        boolean refreshOutlines =
                round != null && (previousRing != round.ring() || previousShowdown != showdown);
        if (round != null) previousRing = round.ring();
        previousShowdown = showdown;
        if (round != null && (tick % 5 == 0 || refreshOutlines)) {
            double next =
                    frame.state() == BorderTimeline.State.IDLE
                            ? overtime
                                    ? 0
                                    : map.getBorderStages().stream()
                                            .mapToDouble(BorderTimeline.Stage::size)
                                            .filter(s -> s < frame.size())
                                            .findFirst()
                                            .orElse(0)
                            : frame.target();
            plan.draw(frame.size(), next, gates.outerOpen(), gates.centerOpen());
        }
        for (var entry : groups.entrySet()) {
            int team = entry.getKey();
            var allies = entry.getValue();
            List<Player> prey =
                    round == null
                            ? List.of()
                            : groups.getOrDefault(round.ring().prey(team), List.of());
            List<Player> hunters =
                    round == null
                            ? List.of()
                            : groups.getOrDefault(round.ring().hunter(team), List.of());
            for (var viewer : allies) {
                if (tick % 10 == 0 || refreshOutlines)
                    outlines.sync(viewer, allies, showdown ? prey : List.of());
                if (round == null) continue;
                var cold = readings.get(viewer.getUniqueId());
                if (cold == null) continue;
                double distance =
                        BorderTimeline.distance(
                                viewer.getX(),
                                viewer.getZ(),
                                center.getX(),
                                center.getZ(),
                                frame.size());
                signals.display(viewer, round, tick, cold, distance, hunters, prey);
                if ((tick % 5 == 0 || refreshOutlines) && !round.frozen(viewer.getUniqueId()))
                    plan.push(viewer, allies);
            }
        }
        readings.clear();
    }

    void freeze(Player player) {
        signals.resetCold(player);
        ice.freeze(player);
        signals.overlay(player, 1);
    }

    void thaw(Player player, HuntRound round, boolean overtime) {
        ice.thaw(player, (int) round.pickCooldown(player.getUniqueId()), overtime);
        signals.overlay(player, 0);
    }

    void reapply(Player viewer) {
        if (closed) return;
        borders.apply(viewer, true);
        if (plan != null) plan.clear(viewer);
    }

    void clear(Player player) {
        var id = player.getUniqueId();
        readings.remove(id);
        boolean kit = equipped.remove(id);
        ResourceCleanup.run(
                () -> ice.clear(player),
                () -> signals.clear(player),
                () -> outlines.clear(player),
                () -> borders.clear(player),
                () -> {
                    if (plan != null) plan.clear(player);
                },
                () -> {
                    if (!kit) return;
                    player.getInventory().clear();
                    player.setCooldown(Material.BOW, 0);
                    player.setCooldown(Material.DIAMOND_PICKAXE, 0);
                    player.setArrowsInBody(0);
                });
    }

    void forget(UUID id) {
        equipped.remove(id);
        readings.remove(id);
        signals.forget(id);
        borders.forget(id);
        ice.forget(id);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        var cleanup = new ArrayList<Runnable>();
        for (var id : equipped)
            cleanup.add(
                    () -> {
                        var p = Bukkit.getPlayer(id);
                        if (p != null) clear(p);
                        else forget(id);
                    });
        cleanup.add(ice::close);
        cleanup.add(signals::close);
        cleanup.add(outlines::close);
        cleanup.add(borders::close);
        if (plan != null) cleanup.add(plan::close);
        ResourceCleanup.run(cleanup.toArray(Runnable[]::new));
    }
}

package ink.ziip.championshipscore.platform.bukkit.minehunt;

import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntReplayEngine;
import ink.ziip.championshipscore.minehunt.rules.replay.MineHuntSettlement;
import ink.ziip.championshipscore.platform.bukkit.minehunt.mechanics.MineHuntEvents;
import ink.ziip.championshipscore.platform.bukkit.minehunt.tracking.MineHuntCompassSupport;
import ink.ziip.championshipscore.platform.bukkit.minehunt.tracking.RunnerPositionSnapshot;
import ink.ziip.championshipscore.platform.bukkit.minehunt.tracking.RunnerPositionTracker;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.RichMessageFormat;
import ink.ziip.championshipscore.platform.bukkit.world.WorldTriad;
import ink.ziip.championshipscore.platform.bukkit.world.portal.PortalDepartureListener;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import net.kyori.adventure.text.Component;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.HandlerList;
import org.bukkit.generator.structure.Structure;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Shared survival match. A host owns admission, managed spectators and durable settlement. */
public final class MineHuntMatch implements AutoCloseable, PortalDepartureListener {
    public interface Host {
        /** These identity predicates must be safe to query on any region. */
        boolean current();

        boolean participant(UUID id);

        boolean audience(UUID id);

        /** Effects are delivered to the global scheduler. */
        void eliminated(UUID id);

        void settled(MineHuntSettlement settlement);

        void broadcast(Component message);
    }

    private final WorldTriad worlds;
    private final MineHuntManifestPayload rules;
    private final PlatformScheduler scheduler;
    private final MineHuntCompassSupport compass;
    private final RichMessageFormat format;
    private final Plugin plugin;
    private final Host host;
    private final MineHuntReplayEngine replay;
    private final MineHuntScatter scatter;
    private final RunnerPositionTracker tracker = new RunnerPositionTracker();
    private final MineHuntEvents events;
    // Guarded by replay so a deadline and the competing observation form one transition.
    private final Map<UUID, Long> disconnected = new HashMap<>();
    private final Set<UUID> eliminatedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> released = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean stronghold = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private ScheduledTask clock;
    private volatile long started;
    private long tick;
    private boolean prepared;

    public WorldTriad worlds() {
        return worlds;
    }

    public MineHuntManifestPayload rules() {
        return rules;
    }

    public boolean boundCompass(org.bukkit.inventory.ItemStack item) {
        return compass.bound(item);
    }

    public MineHuntMatch(
            Plugin plugin, WorldTriad worlds, MineHuntManifestPayload rules, Host host) {
        this.plugin = Objects.requireNonNull(plugin);
        this.worlds = Objects.requireNonNull(worlds);
        this.rules = Objects.requireNonNull(rules);
        this.host = Objects.requireNonNull(host);
        replay = new MineHuntReplayEngine(rules.runners(), rules.hunters());
        scheduler = new PlatformScheduler(plugin);
        scatter =
                new MineHuntScatter(
                        plugin,
                        worlds.overworld(),
                        rules,
                        id -> current() && host.participant(id) && alive(id));
        compass = new MineHuntCompassSupport(plugin, tracker, rules);
        format = compass.format();
        events = new MineHuntEvents(this, scheduler);
    }

    public CompletionStage<Void> prepare() {
        if (prepared || !current())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Invalid MineHunt preparation"));
        prepared = true;
        plugin.getServer().getPluginManager().registerEvents(events, plugin);
        return scatter.prepare();
    }

    /** Call from the global thread after a successful prepare. */
    public void start() {
        if (!prepared || started != 0 || !current())
            throw new IllegalStateException("Invalid MineHunt start");
        started = System.nanoTime();
        for (var id : replay.livingRunners()) announceRole(id, true);
        for (var id : replay.livingHunters()) announceRole(id, false);
        clock = scheduler.runGlobalTimer(this::pulse, 1, 1);
    }

    private void announceRole(UUID id, boolean runner) {
        var player = plugin.getServer().getPlayer(id);
        if (player == null) return;
        scheduler.runEntity(
                player,
                () -> {
                    if (connected(player) && playing(player))
                        player.sendMessage(
                                text(
                                        runner ? "runner-start" : "hunter-start",
                                        runner ? "<green>Runner" : "<red>Hunter",
                                        Map.of()));
                });
    }

    public long elapsedMillis() {
        var result = replay.settlement();
        if (result.isPresent()) return result.get().elapsedMillis();
        return started == 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    public int freezeSeconds() {
        return Math.max(0, rules.hunterFreezeSeconds() - (int) (elapsedMillis() / 1000));
    }

    public int runners() {
        return replay.livingRunners().size();
    }

    public int hunters() {
        return replay.livingHunters().size();
    }

    public boolean alive(UUID id) {
        return replay.alive(id);
    }

    public boolean frozen(UUID id) {
        return rules.hunters().contains(id) && alive(id) && freezeSeconds() > 0;
    }

    public Optional<MineHuntSettlement> stopDecision() {
        stopped.set(true);
        return replay.stop();
    }

    public Location placedSpawn(UUID id) {
        return scatter.placedSpawn(id);
    }

    public Location spawn(UUID id) {
        return scatter.spawn(id);
    }

    public boolean current() {
        return !closed.get() && host.current();
    }

    public boolean running() {
        return started != 0 && !stopped.get() && current() && replay.settlement().isEmpty();
    }

    public boolean audience(UUID id) {
        return current() && host.audience(id);
    }

    public boolean connected(Player player) {
        return current()
                && player.isOnline()
                && plugin.getServer().getPlayer(player.getUniqueId()) == player;
    }

    public boolean playing(Player p) {
        var id = p.getUniqueId();
        return running()
                && alive(id)
                && host.participant(id)
                && worlds.contains(p.getWorld())
                && !SpectatorStateService.isSpectatorMode(p.getGameMode());
    }

    public boolean canAttack(UUID id) {
        return running() && alive(id) && host.participant(id) && !frozen(id);
    }

    public boolean restricted(Player player) {
        return current()
                && worlds.contains(player.getWorld())
                && host.audience(player.getUniqueId())
                && (!playing(player) || frozen(player.getUniqueId()));
    }

    @Override
    public void departing(Entity entity, Location from, World destination) {
        if (entity instanceof Player p
                && playing(p)
                && rules.runners().contains(p.getUniqueId())
                && worlds.contains(from.getWorld())
                && worlds.contains(destination))
            tracker.depart(p.getUniqueId(), RunnerPositionSnapshot.of(from, p.getName()));
    }

    private void drainExpired(long now) {
        assert Thread.holdsLock(replay);
        if (disconnected.isEmpty()) return;
        var expired =
                disconnected.entrySet().stream()
                        .filter(entry -> now - entry.getValue() >= 0)
                        .sorted(
                                Map.Entry.<UUID, Long>comparingByValue()
                                        .thenComparing(Map.Entry.comparingByKey()))
                        .map(Map.Entry::getKey)
                        .toList();
        for (var id : expired) {
            disconnected.remove(id);
            expire(id);
        }
    }

    private void pulse() {
        if (!running()) return;
        synchronized (replay) {
            drainExpired(System.nanoTime());
            if (replay.settlement().isPresent()) return;
        }
        long frame = tick++;
        boolean compassDue = frame % rules.settings().compassIntervalTicks() == 0;
        boolean second = frame % 20 == 0;
        boolean release = freezeSeconds() == 0 && !released.containsAll(replay.livingHunters());
        if (!second && !compassDue && !release) return;
        for (UUID id : rules.runners()) if (second || compassDue) queue(id, compassDue, second);
        for (UUID id : rules.hunters())
            if (second || compassDue || !released.contains(id)) queue(id, compassDue, second);
    }

    private void queue(UUID id, boolean compassDue, boolean second) {
        if (!alive(id)) return;
        Player p = plugin.getServer().getPlayer(id);
        if (p == null) return;
        scheduler.runEntity(
                p,
                () -> {
                    if (!connected(p) || !playing(p) || p.isDead()) return;
                    if (rules.runners().contains(id)) {
                        var loc = p.getLocation();
                        tracker.publish(id, RunnerPositionSnapshot.of(loc, p.getName()));
                        // Structure lookups can follow references to starts up to eight chunks
                        // away.
                        if (second
                                && !stronghold.get()
                                && loc.getWorld() == worlds.overworld()
                                && Bukkit.isOwnedByCurrentRegion(loc, 8)
                                && loc.getWorld().hasStructureAt(loc, Structure.STRONGHOLD))
                            announceStronghold(p);
                    } else if (frozen(id)) {
                        if (second) {
                            p.addPotionEffect(
                                    new PotionEffect(
                                            PotionEffectType.BLINDNESS,
                                            45,
                                            0,
                                            false,
                                            false,
                                            false));
                            p.sendActionBar(
                                    text(
                                            "freeze",
                                            "<gold>Release in %time%s</gold>",
                                            Map.of("time", freezeSeconds())));
                        }
                    } else {
                        boolean first = released.add(id);
                        if (first) {
                            p.removePotionEffect(PotionEffectType.BLINDNESS);
                            p.sendActionBar(
                                    text("released", "<green>Hunt started</green>", Map.of()));
                        }
                        if (first || compassDue) point(p, false);
                    }
                });
    }

    public void point(Player player, boolean cycle) {
        if (playing(player)
                && rules.hunters().contains(player.getUniqueId())
                && !frozen(player.getUniqueId())
                && !player.isDead()) compass.update(player, replay.livingRunners(), cycle);
    }

    private Component text(String key, String fallback, Map<String, ?> fields) {
        return ComponentTemplates.render(
                format.parse(rules.messages().getOrDefault("minehunt." + key, fallback)),
                ComponentTemplates.arguments(fields));
    }

    public void announceStronghold(Player runner) {
        if (!playing(runner)
                || !rules.runners().contains(runner.getUniqueId())
                || runner.getWorld() != worlds.overworld()
                || !stronghold.compareAndSet(false, true)) return;
        var at = runner.getLocation();
        var message =
                text(
                        "stronghold",
                        "<gold>Stronghold %x% %y% %z%</gold>",
                        Map.of(
                                "x",
                                at.getBlockX(),
                                "y",
                                at.getBlockY(),
                                "z",
                                at.getBlockZ(),
                                "runner",
                                runner.getName()));
        scheduler.runGlobal(
                () -> {
                    if (running()) host.broadcast(message);
                });
    }

    public void disconnected(UUID id) {
        if (!current() || !alive(id)) return;
        tracker.offline(id);
        if (!running()) return;
        synchronized (replay) {
            if (!alive(id) || stopped.get() || replay.settlement().isPresent()) return;
            disconnected.putIfAbsent(
                    id,
                    System.nanoTime()
                            + TimeUnit.SECONDS.toNanos(rules.settings().disconnectGraceSeconds()));
        }
    }

    public void reconnected(Player p) {
        var id = p.getUniqueId();
        if (!current()) return;
        synchronized (replay) {
            drainExpired(System.nanoTime());
            disconnected.remove(id);
        }
        if (audience(id) && (rules.runners().contains(id) || rules.hunters().contains(id))) {
            respawnIfDead(p);
            scheduler.runEntity(
                    p,
                    () -> {
                        if (connected(p)) point(p, false);
                    });
        }
    }

    public void respawnIfDead(Player player) {
        scheduler.runEntityLater(
                player,
                () -> {
                    if (connected(player) && audience(player.getUniqueId()) && player.isDead())
                        player.spigot().respawn();
                },
                2);
    }

    public void death(UUID victim, UUID killer) {
        if (!running()) return;
        synchronized (replay) {
            drainExpired(System.nanoTime());
            observe(victim, replay.death(victim, killer, elapsedMillis()));
        }
    }

    private void expire(UUID id) {
        if (alive(id)) observe(id, replay.disconnectTimeout(id, elapsedMillis()));
    }

    public void forfeit(UUID id) {
        if (!running()) return;
        synchronized (replay) {
            drainExpired(System.nanoTime());
            if (alive(id)) observe(id, replay.forfeit(id, elapsedMillis()));
        }
    }

    public void dragon() {
        if (!running()) return;
        synchronized (replay) {
            drainExpired(System.nanoTime());
            observe(null, replay.dragonSlain(elapsedMillis()));
        }
    }

    private void observe(UUID id, Optional<MineHuntSettlement> result) {
        boolean eliminated = id != null && !alive(id) && eliminatedPlayers.add(id);
        if (!eliminated && result.isEmpty()) return;
        if (eliminated) {
            tracker.offline(id);
            disconnected.remove(id);
        }
        scheduler.runGlobal(
                () -> {
                    if (!current()) return;
                    try {
                        if (eliminated && host.audience(id)) host.eliminated(id);
                    } finally {
                        if (current()) result.ifPresent(host::settled);
                    }
                });
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        stopped.set(true);
        replay.stop();
        if (clock != null) clock.cancel();
        HandlerList.unregisterAll(events);
        events.clearChests(plugin, scheduler);
        for (UUID id : rules.hunters()) {
            var player = plugin.getServer().getPlayer(id);
            if (player != null && plugin.isEnabled())
                scheduler.runEntity(
                        player,
                        () -> {
                            if (plugin.getServer().getPlayer(id) != player) return;
                            if (!released.contains(id))
                                player.removePotionEffect(PotionEffectType.BLINDNESS);
                            compass.remove(player);
                        });
        }
    }
}

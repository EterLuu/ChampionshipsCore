package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.core.world.template.MatchWorld;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Pins each scheduled map through settlement and the gaps between rounds. */
final class ScheduleWorlds implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final Set<MatchWorld> mounts = new LinkedHashSet<>();
    private final Map<Integer, MatchWorld> byRound = new HashMap<>();
    private final Map<BaseGameInstance, org.bukkit.Location> waitingSpawns =
            new IdentityHashMap<>();
    private final List<BaseGameInstance> rounds = new ArrayList<>();
    private final Set<ArenaChunkPreloader.ChunkTicket> tickets = new LinkedHashSet<>();
    private ArenaLease legacy = ArenaLease.empty();
    private boolean closed;
    private boolean grid;

    ScheduleWorlds(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    CompletableFuture<Void> stage(EventStartSelection plan) {
        var manager = plugin.getGameManager().getAreaManager(plan.game());
        if (manager == null || manager.remoteExecutionConfigured()) return legacy.ready();
        var names = new LinkedHashSet<String>();
        var published = new LinkedHashMap<Integer, MapTemplateId>();
        for (var round : plan.rounds()) {
            var area = manager.getArea(round.name());
            if (area == null) throw new IllegalStateException("Missing arena " + round.name());
            rounds.add(area);
            if (area.hasPublishedTemplate()) published.put(rounds.size(), area.templateId());
            else names.addAll(area.eventWorlds());
        }
        boolean allConsumable = published.values().stream().allMatch(this::isConsumable);
        grid =
                allConsumable
                        && rounds.size() > 1
                        && switch (plan.game()) {
                            case TGTTOS, TNTRun, SkyWars, SkyBlockle -> true;
                            // Reuse the procedural arena when the same map cycles for all three
                            // rounds.
                            case FrostbiteConquest, FrostbiteFrenzy, RiptideRush ->
                                    new HashSet<>(published.values()).size() > 1;
                            default -> false;
                        };
        if (!names.isEmpty()) legacy = plugin.getWorldManager().virtualization().acquire(names);
        if (grid && published.size() == rounds.size()) {
            var composite = acquire(List.copyOf(published.values()));
            published.keySet().forEach(round -> byRound.put(round, composite));
        } else {
            // During migration keep legacy rounds on their own registered worlds. A published
            // disposable grid cell can still be played once, even in a mixed rotation.
            var pinned = new HashMap<MapTemplateId, MatchWorld>();
            published.forEach(
                    (round, id) ->
                            byRound.put(
                                    round,
                                    grid
                                            ? acquire(List.of(id))
                                            : pinned.computeIfAbsent(
                                                    id, key -> acquire(List.of(key)))));
        }
        var ready = new ArrayList<CompletableFuture<Void>>();
        ready.add(legacy.ready());
        for (var mount : mounts) ready.add(mount.ready());
        return CompletableFuture.allOf(ready.toArray(CompletableFuture[]::new));
    }

    private boolean isConsumable(MapTemplateId id) {
        try {
            return MatchWorld.consumptionMode(plugin, id)
                    == ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.CONSUMABLE;
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private MatchWorld acquire(List<MapTemplateId> ids) {
        var match = MatchWorld.acquire(plugin, ids);
        mounts.add(match);
        return match;
    }

    MatchWorld world(BaseGameInstance area, int round) {
        if (closed || mounts.isEmpty()) return null;
        var expected = rounds.get(round - 1).templateId();
        if (!expected.equals(area.templateId()))
            throw new IllegalStateException("Unexpected round map");
        return byRound.get(round);
    }

    void admitted(BaseGameInstance area, int current) {
        if (area.usesTemplateWorld()) {
            var spawn = area.getSpectatorSpawnLocation();
            if (spawn != null) waitingSpawns.put(area, spawn.clone());
        }
        warmNext(current);
    }

    org.bukkit.Location waitingSpawn(BaseGameInstance area) {
        var spawn = waitingSpawns.get(area);
        return spawn == null ? null : spawn.clone();
    }

    private void warmNext(int current) {
        if (!grid || closed || mounts.isEmpty() || current >= rounds.size()) return;
        var next = rounds.get(current);
        var id = next.templateId();
        var mount = byRound.get(current + 1);
        if (mount == null) return;
        var view = mount.project(next.mapDefinition(), id, current + 1);
        // The regular admission barrier still verifies all required chunks before play.
        ArenaChunkPreloader.preload(plugin, view.roundPreloadLocations(), 1, tickets, () -> !closed)
                .exceptionally(
                        error -> {
                            plugin.getLogger()
                                    .log(
                                            Level.WARNING,
                                            "Could not prewarm round " + (current + 1),
                                            error);
                            return null;
                        });
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        waitingSpawns.clear();
        try {
            ArenaChunkPreloader.release(plugin, tickets);
        } finally {
            legacy.close();
            mounts.forEach(MatchWorld::close);
        }
    }
}

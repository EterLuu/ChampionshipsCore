package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.arena.ArenaChunkPreloader;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.core.world.template.MatchWorld;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Location;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Pins each scheduled map through settlement and the gaps between rounds. */
final class ScheduleWorlds implements AutoCloseable {
    private final RuntimePlugin plugin;
    private final Set<MatchWorld> mounts = new LinkedHashSet<>();
    private final Map<Integer, MatchWorld> byRound = new HashMap<>();
    private final Map<ArenaSlot<?>, List<Location>> waitingSpawns = new IdentityHashMap<>();
    private final List<ArenaSlot<?>> rounds = new ArrayList<>();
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
        if (!published.isEmpty() && published.size() != rounds.size()
                || published.isEmpty() && names.size() > 1 && rounds.size() > 1) {
            var missing =
                    plan.rounds().stream()
                            .filter(r -> !manager.getArea(r.name()).hasPublishedTemplate())
                            .findFirst()
                            .orElseThrow();
            throw new IllegalStateException(
                    "Unpublished formal map "
                            + plan.game().name()
                            + "/"
                            + missing.name()
                            + " cannot mix worlds");
        }
        if (published.isEmpty()) {
            if (!names.isEmpty()) legacy = plugin.getWorldManager().virtualization().acquire(names);
            return legacy.ready();
        }
        var auxiliary = rounds.getFirst().formalAuxiliaryTemplates();
        for (var id : auxiliary)
            if (!plugin.getWorldManager().published(id))
                throw new IllegalStateException("Unpublished formal lesson " + id);
        var reset = RoundReset.forGame(plan.game());
        var distinct = new LinkedHashSet<>(published.values());
        boolean consumable = isConsumable(published.get(1));
        if (distinct.stream().anyMatch(id -> isConsumable(id) != consumable))
            throw new IllegalStateException("Mixed consumption modes " + distinct);
        if (consumable) {
            grid = rounds.size() > 1 && (reset == RoundReset.GRID_CELL || distinct.size() > 1);
            var ids = grid ? List.copyOf(published.values()) : List.of(published.get(1));
            var match = MatchWorld.acquire(plugin, ids, auxiliary);
            mounts.add(match);
            published.keySet().forEach(round -> byRound.put(round, match));
        } else {
            if (reset == RoundReset.GRID_CELL || !auxiliary.isEmpty())
                throw new IllegalStateException("Disposable grid required for " + distinct);
            var pinned = new HashMap<MapTemplateId, MatchWorld>();
            published.forEach(
                    (round, id) ->
                            byRound.put(
                                    round,
                                    pinned.computeIfAbsent(id, key -> acquire(List.of(key)))));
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

    MatchWorld world(ArenaSlot<?> area, int round) {
        if (closed || mounts.isEmpty()) return null;
        var expected = rounds.get(round - 1).templateId();
        if (!expected.equals(area.templateId()))
            throw new IllegalStateException("Unexpected round map");
        return byRound.get(round);
    }

    void admitted(ArenaSlot<?> area, int current) {
        captureWaitingSpawns(area);
        warmNext(current);
    }

    void captureWaitingSpawns(ArenaSlot<?> area) {
        var spawns =
                area.spectatorArenaLocations().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(Map.Entry::getValue)
                        .filter(Objects::nonNull)
                        .map(Location::clone)
                        .toList();
        if (spawns.isEmpty())
            spawns =
                    area.namedSpectatorLocations().entrySet().stream()
                            .sorted(Map.Entry.comparingByKey())
                            .map(Map.Entry::getValue)
                            .filter(Objects::nonNull)
                            .map(Location::clone)
                            .toList();
        if (spawns.isEmpty()) {
            var fallback = area.getSpectatorSpawnLocation();
            if (fallback != null) spawns = List.of(fallback.clone());
        }
        if (!spawns.isEmpty()) waitingSpawns.put(area, spawns);
    }

    Location waitingSpawn(ArenaSlot<?> area, UUID id) {
        var points = waitingSpawns.get(area);
        return points == null
                ? null
                : points.get(Math.floorMod(id.hashCode(), points.size())).clone();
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

    enum RoundReset {
        STATE_ONLY,
        REBUILD_IN_PLACE,
        GRID_CELL;

        static RoundReset forGame(GameTypeEnum game) {
            return switch (game) {
                case TGTTOS, TNTRun, SkyWars, SkyBlockle -> GRID_CELL;
                case RiptideRush, FrostbiteConquest, FrostbiteShowdown, BuildMart ->
                        REBUILD_IN_PLACE;
                case FrostHunter,
                        HotyCodyDusky,
                        LaserShowdown,
                        ParkourTag,
                        BattleBox,
                        LaserBox,
                        AceRace,
                        ParkourWarrior,
                        CraftingFeast,
                        IAmNotARobot,
                        Dodgebolt,
                        SulfurSoccer,
                        DragonEggCarnival,
                        Bingo,
                        MineHunt ->
                        STATE_ONLY;
            };
        }
    }
}

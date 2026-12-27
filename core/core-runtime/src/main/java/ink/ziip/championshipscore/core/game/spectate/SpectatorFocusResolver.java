package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.session.MatchSession;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.*;

/** Run-local selections. The roster and spatial buckets are shared across viewers for one tick. */
public final class SpectatorFocusResolver {
    public record Destination(int arena, ChampionshipTeam team, Location location) {}

    private record Cell(int x, int z) {
        static Cell at(Location at) {
            return new Cell(Math.floorDiv(at.getBlockX(), 12), Math.floorDiv(at.getBlockZ(), 12));
        }
    }

    private List<ArenaSlot<?>> copies = List.of();
    private int copyTick = Integer.MIN_VALUE;

    /** Read the already mounted copies without invoking an arena manager's resize path. */
    List<ArenaSlot<?>> activeCopies() {
        int now = Bukkit.getCurrentTick();
        if (copyTick != now) {
            var home = match.slot();
            copies =
                    home.plugin()
                            .getGameManager()
                            .getSpectatableMapInstances(
                                    home.getGameTypeEnum(), home.getGameConfig().getConfigName());
            copyTick = now;
        }
        return copies;
    }

    private final MatchSession<?> match;
    private final Map<UUID, SpectatorFocus> choices = new HashMap<>();
    private final Map<UUID, ChampionshipTeam> teams = new HashMap<>();
    private final Map<ChampionshipTeam, List<UUID>> active = new HashMap<>();
    private final Map<Integer, List<UUID>> courts = new HashMap<>();
    private final Map<Cell, Map<UUID, Location>> cells = new HashMap<>();
    private final Map<Integer, Destination> destinations = new LinkedHashMap<>();
    private int tick = Integer.MIN_VALUE;
    private int bout = -1;

    public SpectatorFocusResolver(MatchSession<?> match) {
        this.match = match;
    }

    public boolean multi() {
        return switch (match.slot().getGameTypeEnum()) {
            case BattleBox,
                    ParkourTag,
                    LaserBox,
                    FrostbiteShowdown,
                    LaserShowdown,
                    HotyCodyDusky,
                    CraftingFeast,
                    BuildMart,
                    IAmNotARobot ->
                    true;
            default -> false;
        };
    }

    private void refresh() {
        if (bout != match.boutIndex()) {
            choices.clear();
            bout = match.boutIndex();
            tick = Integer.MIN_VALUE;
        }
        int now = Bukkit.getCurrentTick();
        if (tick == now) return;
        tick = now;
        teams.clear();
        active.clear();
        courts.clear();
        cells.clear();
        destinations.clear();
        if (multi()) {
            if (match.hasTeamBaseMenu()) {
                match.spectatorTeamBases()
                        .forEach(
                                (team, at) -> {
                                    int index = match.teams().indexOf(team);
                                    destinations.put(index, new Destination(index, team, at));
                                });
                destinations.put(-1, new Destination(-1, null, match.spectatorHub()));
            } else
                match.focusLocations()
                        .forEach(
                                (index, at) -> {
                                    if (at != null)
                                        destinations.put(
                                                index,
                                                new Destination(
                                                        index, match.stationTeam(index), at));
                                });
        }
        for (var team : match.teams())
            for (var id : team.getMembers()) {
                if (!match.contains(id)) continue;
                teams.put(id, team);
                var player = Bukkit.getPlayer(id);
                if (player == null
                        || !player.isOnline()
                        || player.isDead()
                        || !match.isGameplayParticipant(player)) continue;
                active.computeIfAbsent(team, k -> new ArrayList<>()).add(id);
                var at = player.getLocation();
                cells.computeIfAbsent(Cell.at(at), k -> new LinkedHashMap<>()).put(id, at);
                if (multi())
                    courts.computeIfAbsent(match.focusArena(id), k -> new ArrayList<>()).add(id);
            }
    }

    public List<UUID> teammates(UUID viewer) {
        refresh();
        return active.getOrDefault(teams.get(viewer), List.of()).stream()
                .filter(id -> !viewer.equals(id) && match.isGameplayParticipant(id))
                .toList();
    }

    public List<Destination> destinations() {
        refresh();
        return List.copyOf(destinations.values());
    }

    /** Preserve sparse physical indices and the venue's configured order. */
    public Destination next(int current) {
        var options = destinations();
        if (options.isEmpty()) return null;
        for (int i = 0; i < options.size(); i++)
            if (options.get(i).arena() == current) return options.get((i + 1) % options.size());
        return options.getFirst();
    }

    public void forget(UUID viewer) {
        choices.remove(viewer);
    }

    public void select(UUID viewer, SpectatorFocus focus) {
        refresh();
        choices.put(viewer, focus);
    }

    public SpectatorFocus selected(UUID viewer) {
        refresh();
        return choices.get(viewer);
    }

    public SpectatorFocus resolve(Player viewer, boolean external) {
        refresh();
        var id = viewer.getUniqueId();
        var choice = choices.get(id);
        if (choice != null) {
            if (choice.player() != null) {
                if (teams.containsKey(choice.player())
                        && match.isGameplayParticipant(choice.player()))
                    return subject(choice.player());
            } else if (choice.arena() >= 0) {
                var dest = destinations.get(choice.arena());
                if (dest != null && Objects.equals(dest.team(), choice.team()))
                    return at(dest, viewer.getLocation());
            } else if (choice.team() == null || match.teams().contains(choice.team()))
                return team(choice.team(), -1);
            choices.remove(id);
        }
        if (!external) return team(teams.get(id), match.focusArena(id));
        Location at = viewer.getLocation();
        if (!multi()) {
            UUID nearest = nearest(at);
            return nearest == null ? SpectatorFocus.OVERVIEW : subject(nearest);
        }
        // Physical indices are sparse. Only assigned cells (at most the match capacity)
        // participate.
        Destination closest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var dest : destinations.values()) {
            if (dest.arena() < 0 || !Objects.equals(at.getWorld(), dest.location().getWorld()))
                continue;
            if (match.focusContains(dest.arena(), at)) return at(dest, at);
            if (dest.team() != null) continue;
            double d = distanceSquared(dest.location(), at);
            if (d < distance) {
                closest = dest;
                distance = d;
            }
        }
        return closest == null ? SpectatorFocus.OVERVIEW : at(closest, at);
    }

    private static double distanceSquared(Location a, Location b) {
        double x = a.getX() - b.getX(), y = a.getY() - b.getY(), z = a.getZ() - b.getZ();
        return x * x + y * y + z * z;
    }

    private UUID nearest(Location at) {
        var cell = Cell.at(at);
        double best = 144;
        UUID nearest = null;
        for (int x = cell.x() - 1; x <= cell.x() + 1; x++)
            for (int z = cell.z() - 1; z <= cell.z() + 1; z++) {
                var bucket = cells.get(new Cell(x, z));
                if (bucket == null) continue;
                for (var entry : bucket.entrySet()) {
                    var location = entry.getValue();
                    if (!Objects.equals(location.getWorld(), at.getWorld())) continue;
                    double d = distanceSquared(location, at);
                    if (d <= best) {
                        nearest = entry.getKey();
                        best = d;
                    }
                }
            }
        return nearest;
    }

    private SpectatorFocus subject(UUID id) {
        return new SpectatorFocus(match.focusArena(id), teams.get(id), id);
    }

    private SpectatorFocus team(ChampionshipTeam team, int arena) {
        if (team == null) return SpectatorFocus.OVERVIEW;
        var players = active.get(team);
        if (players != null)
            for (var id : players) if (match.isGameplayParticipant(id)) return subject(id);
        return new SpectatorFocus(arena, team, null);
    }

    private SpectatorFocus at(Destination dest, Location at) {
        if (dest.team() != null) return team(dest.team(), dest.arena());
        var roster = courts.getOrDefault(dest.arena(), List.of());
        UUID nearby = nearest(at);
        UUID player =
                nearby != null && match.focusArena(nearby) == dest.arena()
                        ? nearby
                        : roster.isEmpty() ? null : roster.getFirst();
        return new SpectatorFocus(dest.arena(), teams.get(player), player);
    }
}

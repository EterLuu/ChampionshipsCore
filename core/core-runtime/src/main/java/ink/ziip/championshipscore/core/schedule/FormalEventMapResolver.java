package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.GameStartArguments;
import ink.ziip.championshipscore.core.game.start.GameStartRules;
import ink.ziip.championshipscore.core.game.start.GameStartService;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.game.start.StartTargets;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.IntStream;

/** Resolves formal-event map registration names from the single CCConfig contract. */
public final class FormalEventMapResolver {
    private FormalEventMapResolver() {}

    static EventStartSelection plan(RuntimePlugin plugin, GameStartArguments arguments) {
        var service = new GameStartService(plugin);
        var game = arguments.game();
        var teams = service.resolveEventTeams(arguments);
        var arenas = arguments.arenas();
        List<String> candidates;
        boolean automatic = false;
        if (arguments.map() != null) {
            String requested =
                    selectableMaps(plugin, game).stream()
                            .filter(arguments.map()::equalsIgnoreCase)
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new IllegalArgumentException(
                                                    MessageConfig.logText(
                                                            "logs.server.schedule.map-missing",
                                                            arguments.map())));
            candidates = List.of(requested);
        } else {
            var configured = plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
            candidates = pool(plugin, game, configured);
            automatic = automaticCapacitySelection(game, configured);
        }
        if (candidates.isEmpty())
            throw new IllegalArgumentException(
                    MessageConfig.logText("logs.server.schedule.no-maps"));

        // Automatic copy and lane allocations may skip maps with too little capacity.
        var options =
                automatic
                        ? candidates.stream().map(List::of).iterator()
                        : List.of(candidates).iterator();
        while (true) {
            var rounds = roundMaps(game, options.next(), teams.size());
            try {
                var targets = new HashMap<String, RoundMap>();
                for (String name : new LinkedHashSet<>(rounds))
                    targets.put(name, service.planMap(game, name, teams, arenas));
                return new EventStartSelection(
                        game, rounds.stream().map(targets::get).toList(), new EventRoster(teams));
            } catch (IllegalArgumentException unavailable) {
                if (!options.hasNext()) throw unavailable;
            }
        }
    }

    private static boolean automaticCapacitySelection(GameTypeEnum game, List<String> configured) {
        return configured.isEmpty()
                && (game.pairedCopies()
                        || game == GameTypeEnum.CraftingFeast
                        || game == GameTypeEnum.IAmNotARobot);
    }

    public static boolean hasCapacity(RuntimePlugin plugin, GameTypeEnum game, int count) {
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null || count < 2) return false;
        var configured = plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
        var candidates = pool(plugin, game, configured);
        if (candidates.isEmpty()) return false;
        var targets = new StartTargets(slot -> true);
        java.util.function.Predicate<String> ready =
                name -> {
                    if (!plugin.getPrepareSessionManager().canStart(game, name)) return false;
                    if (!game.pairedCopies() && !game.internalArenas()) return true;
                    try {
                        targets.forEvent(
                                game, manager.getMapInstances(name), count, ArenaSelection.auto());
                        return true;
                    } catch (IllegalArgumentException | IllegalStateException unavailable) {
                        return false;
                    }
                };
        if (automaticCapacitySelection(game, configured))
            return candidates.stream().anyMatch(ready);
        return roundMaps(game, candidates, count).stream().distinct().allMatch(ready);
    }

    static List<String> roundMaps(GameTypeEnum game, List<String> selected, int teamCount) {
        if (selected.isEmpty()) return List.of();
        if (GameStartRules.topology(game) == GameStartRules.Topology.PAIRED_COPIES)
            return Collections.nCopies(
                    FormalPairingScheduler.totalRounds(teamCount), selected.getFirst());
        return switch (game) {
            case FrostbiteFrenzy, FrostbiteConquest, HotyCodyDusky, RiptideRush ->
                    cycle(selected, 3);
            case LaserShowdown, TNTRun -> Collections.nCopies(3, selected.getFirst());
            default -> List.copyOf(selected);
        };
    }

    /** Configured pool, or the stable registration order when no pool is configured. */
    public static @NotNull List<String> maps(
            @NotNull RuntimePlugin plugin, @NotNull GameTypeEnum game) {
        return pool(
                plugin, game, plugin.getConfigurationManager().getCCConfig().formalEventMaps(game));
    }

    private static List<String> pool(
            RuntimePlugin plugin, GameTypeEnum game, List<String> configured) {
        if (!configured.isEmpty())
            return configured.stream().map(name -> canonicalName(plugin, game, name)).toList();

        var available =
                selectableMaps(plugin, game).stream()
                        .sorted(String.CASE_INSENSITIVE_ORDER)
                        .toList();
        if (game == GameTypeEnum.FrostbiteConquest) {
            var flagship =
                    available.stream().filter("polarbreaker_harbor"::equalsIgnoreCase).findFirst();
            if (flagship.isPresent()) return List.of(flagship.get());
        }
        return available;
    }

    /** Registered maps that an administrator can explicitly select for this formal event. */
    public static List<String> selectableMaps(RuntimePlugin plugin, GameTypeEnum game) {
        ArenaSlotManager<?, ?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null) return List.of();
        var registered = manager.getAreaNameList();
        if (game != GameTypeEnum.HotyCodyDusky) return registered;
        var pool = plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
        return registered.stream()
                .filter(name -> pool.stream().anyMatch(name::equalsIgnoreCase))
                .toList();
    }

    /** Snapshots a map sequence in configured order, repeating it as needed for fixed rounds. */
    public static @NotNull List<String> cycle(@NotNull List<String> maps, int rounds) {
        if (maps.isEmpty()) return List.of();
        return IntStream.range(0, rounds).mapToObj(index -> maps.get(index % maps.size())).toList();
    }

    private static String canonicalName(
            @NotNull RuntimePlugin plugin, @NotNull GameTypeEnum game, @NotNull String configured) {
        ArenaSlotManager<?, ?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null || manager.getArea(configured) != null) return configured;
        return manager.getAreaNameList().stream()
                .filter(name -> name.equalsIgnoreCase(configured))
                .min(Comparator.comparing(String::toString))
                .orElse(configured);
    }
}

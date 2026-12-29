package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.game.start.EventStartSelection;
import ink.ziip.championshipscore.core.game.start.FormalCapacityCheck;
import ink.ziip.championshipscore.core.game.start.GameStartArguments;
import ink.ziip.championshipscore.core.game.start.GameStartRules;
import ink.ziip.championshipscore.core.game.start.GameStartService;
import ink.ziip.championshipscore.core.game.start.RoundMap;
import ink.ziip.championshipscore.core.game.start.StartTargets;
import ink.ziip.championshipscore.core.test.TestRoster;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/** Resolves formal-event map registration names from the single CCConfig contract. */
public final class FormalEventMapResolver {
    private FormalEventMapResolver() {}

    static EventStartSelection plan(RuntimePlugin plugin, GameStartArguments arguments) {
        return plan(plugin, arguments, ignored -> {});
    }

    static EventStartSelection plan(
            RuntimePlugin plugin, GameStartArguments arguments, Consumer<String> warning) {
        var service = new GameStartService(plugin, warning);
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
            candidates =
                    fitting(plugin, game, configured, FormalCapacityCheck.roster(teams), arenas);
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
            var selected = options.next();
            var rounds =
                    game.pairedCopies()
                                    && fullSuiteRoster(
                                            plugin, teams, Boolean.getBoolean("cc.test.suite"))
                            ? Collections.nCopies(teams.size() - 1, selected.getFirst())
                            : roundMaps(game, selected, teams.size());
            try {
                var targets = new HashMap<String, RoundMap>();
                for (String name : new LinkedHashSet<>(rounds))
                    targets.put(
                            name,
                            service.planMap(game, name, teams, arenas, arguments.map() != null));
                var resolved = rounds.stream().map(targets::get).toList();
                if (game.pairedCopies()) {
                    int batches =
                            Math.ceilDiv(
                                    teams.size() / 2,
                                    resolved.getFirst().copies().indices().size());
                    if (batches > 1)
                        resolved =
                                Collections.nCopies(resolved.size() * batches, resolved.getFirst());
                }
                return new EventStartSelection(game, resolved, new EventRoster(teams));
            } catch (IllegalArgumentException unavailable) {
                if (!options.hasNext()) throw unavailable;
            }
        }
    }

    // A full isolated matrix exercises every pair. Ordinary formal events keep the nine-round cap.
    static boolean fullSuiteRoster(
            RuntimePlugin plugin, List<ChampionshipTeam> teams, boolean suite) {
        if (!suite || teams.size() != TestRoster.TEAM_COUNT) return false;
        var tests = plugin.getTestSessionManager();
        if (tests == null) return false;
        for (var team : teams) {
            var members = team.getTeamMemberEntries();
            if (members.size() != TestRoster.SEATS_PER_TEAM) return false;
            for (var member : members)
                if (tests.telemetryExpiryMillis(member.getUsername(), member.getUuid()) <= 0)
                    return false;
        }
        return true;
    }

    private static boolean automaticCapacitySelection(GameTypeEnum game, List<String> configured) {
        return configured.isEmpty()
                && (game.pairedCopies()
                        || game == GameTypeEnum.CraftingFeast
                        || game == GameTypeEnum.IAmNotARobot);
    }

    private static List<String> fitting(
            RuntimePlugin plugin,
            GameTypeEnum game,
            List<String> configured,
            FormalCapacityCheck roster,
            ArenaSelection selection) {
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null) return List.of();
        return pool(plugin, game, configured).stream()
                .filter(
                        name -> {
                            try {
                                // A missing configured round is still an error, never silently
                                // replace an unpublished map.
                                if (manager.getMapConfig(name) == null)
                                    return !configured.isEmpty();
                                return roster.assess(manager, game, name, selection).fits();
                            } catch (IllegalArgumentException | IllegalStateException invalid) {
                                return false;
                            }
                        })
                .toList();
    }

    public static boolean hasCapacity(RuntimePlugin plugin, GameTypeEnum game, int count) {
        return hasCapacity(plugin, game, new FormalCapacityCheck(count, 4, count * 4));
    }

    public static boolean hasCapacity(
            RuntimePlugin plugin, GameTypeEnum game, Collection<ChampionshipTeam> teams) {
        return hasCapacity(plugin, game, FormalCapacityCheck.roster(teams));
    }

    private static boolean hasCapacity(
            RuntimePlugin plugin, GameTypeEnum game, FormalCapacityCheck roster) {
        var manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null || roster.teams() < 2) return false;
        var configured = plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
        var candidates = fitting(plugin, game, configured, roster, ArenaSelection.auto());
        if (candidates.isEmpty()) return false;
        var targets = new StartTargets(slot -> true);
        var active = new java.util.HashSet<ArenaSelection>();
        java.util.function.Predicate<String> ready =
                name -> {
                    if (manager.getMapConfig(name) == null
                            || !plugin.getPrepareSessionManager().canStart(game, name))
                        return false;
                    if (!game.pairedCopies() && !game.internalArenas()) return true;
                    try {
                        var assessment = roster.assess(manager, game, name, ArenaSelection.auto());
                        if (game.internalArenas()
                                && !automaticCapacitySelection(game, configured)) {
                            active.add(assessment.arenas());
                            if (active.size() > 1) return false;
                        }
                        targets.forEvent(
                                game,
                                manager.getMapInstances(name),
                                roster.teams(),
                                assessment.arenas());
                        return true;
                    } catch (IllegalArgumentException | IllegalStateException unavailable) {
                        return false;
                    }
                };
        return automaticCapacitySelection(game, configured)
                ? candidates.stream().anyMatch(ready)
                : roundMaps(game, candidates, roster.teams()).stream().distinct().allMatch(ready);
    }

    static List<String> roundMaps(GameTypeEnum game, List<String> selected, int teamCount) {
        if (selected.isEmpty()) return List.of();
        if (GameStartRules.topology(game) == GameStartRules.Topology.PAIRED_COPIES)
            return Collections.nCopies(
                    FormalPairingScheduler.totalRounds(teamCount), selected.getFirst());
        return switch (game) {
            case FrostbiteShowdown, FrostbiteConquest, FrostHunter, HotyCodyDusky, RiptideRush ->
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
                    available.stream().filter("sample_port"::equalsIgnoreCase).findFirst();
            if (flagship.isPresent()) return List.of(flagship.get());
        }
        return available;
    }

    /** Registered maps that an administrator can explicitly select for this formal event. */
    public static List<String> selectableMaps(RuntimePlugin plugin, GameTypeEnum game) {
        ArenaSlotManager<?, ?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null) return List.of();
        return manager.getAreaNameList();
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

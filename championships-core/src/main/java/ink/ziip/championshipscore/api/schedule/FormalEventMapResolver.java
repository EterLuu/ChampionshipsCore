package ink.ziip.championshipscore.api.schedule;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.EventRoster;
import ink.ziip.championshipscore.api.game.start.EventStartSelection;
import ink.ziip.championshipscore.api.game.start.GameStartArguments;
import ink.ziip.championshipscore.api.game.start.GameStartRules;
import ink.ziip.championshipscore.api.game.start.GameStartService;
import ink.ziip.championshipscore.api.game.start.RoundMap;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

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

    static EventStartSelection plan(ChampionshipsCore plugin, GameStartArguments arguments) {
        var service = new GameStartService(plugin);
        var game = arguments.game();
        var teams = service.resolveTeams(arguments, true, GameRunMode.EVENT);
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
                                                    MessageConfig.codeText(
                                                            "schedule-manager.start-or-stop-formal-event-1",
                                                            arguments.map())));
            candidates = List.of(requested);
        } else {
            var configured = plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
            candidates = pool(plugin, game, configured);
            automatic = game == GameTypeEnum.LaserBox && configured.isEmpty();
        }
        if (candidates.isEmpty())
            throw new IllegalArgumentException(
                    MessageConfig.codeText("schedule-manager.start-or-stop-formal-event-3"));

        // Only an unconfigured LaserBox rotation allows falling back to a different map.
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
            @NotNull ChampionshipsCore plugin, @NotNull GameTypeEnum game) {
        return pool(
                plugin, game, plugin.getConfigurationManager().getCCConfig().formalEventMaps(game));
    }

    private static List<String> pool(
            ChampionshipsCore plugin, GameTypeEnum game, List<String> configured) {
        if (!configured.isEmpty())
            return configured.stream().map(name -> canonicalName(plugin, game, name)).toList();

        return selectableMaps(plugin, game).stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    /** Registered maps that an administrator can explicitly select for this formal event. */
    public static List<String> selectableMaps(ChampionshipsCore plugin, GameTypeEnum game) {
        BaseGameInstanceManager<?> manager = plugin.getGameManager().getAreaManager(game);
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
            @NotNull ChampionshipsCore plugin,
            @NotNull GameTypeEnum game,
            @NotNull String configured) {
        BaseGameInstanceManager<?> manager = plugin.getGameManager().getAreaManager(game);
        if (manager == null || manager.getArea(configured) != null) return configured;
        return manager.getAreaNameList().stream()
                .filter(name -> name.equalsIgnoreCase(configured))
                .min(Comparator.comparing(String::toString))
                .orElse(configured);
    }
}

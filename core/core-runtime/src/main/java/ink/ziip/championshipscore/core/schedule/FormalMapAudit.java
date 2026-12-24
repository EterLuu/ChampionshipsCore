package ink.ziip.championshipscore.core.schedule;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.game.start.FormalCapacityCheck;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import java.util.LinkedHashSet;

/** Diagnostic only. A broken pool never prevents other games from booting. */
public final class FormalMapAudit {
    private FormalMapAudit() {}

    public static void run(RuntimePlugin plugin) {
        try {
            var teams = plugin.getTeamManager().getTeamList();
            var roster =
                    teams.isEmpty()
                            ? new FormalCapacityCheck(16, 4, 64)
                            : FormalCapacityCheck.roster(teams);
            for (var game : GameTypeEnum.values()) {
                var manager = plugin.getGameManager().getAreaManager(game);
                var configured =
                        plugin.getConfigurationManager().getCCConfig().formalEventMaps(game);
                if (configured.isEmpty()) continue;
                var required =
                        FinaleGameRegistry.isRegistered(game)
                                ? new FormalCapacityCheck(2, roster.largest(), 2 * roster.largest())
                                : roster;
                for (var map : new LinkedHashSet<>(FormalEventMapResolver.maps(plugin, game))) {
                    String problem;
                    try {
                        if (manager == null || manager.getMapConfig(map) == null)
                            problem = "missing";
                        else if (TemplateConsumptionMode.isTemplateManaged(game)
                                && (manager.getArea(map) == null
                                        || !manager.getArea(map).hasPublishedTemplate()))
                            problem = "unpublished";
                        else
                            problem =
                                    required.assess(manager, game, map, ArenaSelection.auto())
                                            .warning();
                    } catch (RuntimeException invalid) {
                        problem = "invalid " + invalid.getMessage();
                    }
                    if (problem != null)
                        plugin.getLogger()
                                .warning(
                                        "formal-maps "
                                                + game.name()
                                                + "/"
                                                + map
                                                + " "
                                                + problem.replaceAll("[\\r\\n]+", " "));
                }
            }
        } catch (RuntimeException unavailable) {
            plugin.getLogger()
                    .warning(
                            "Formal map audit unavailable "
                                    + unavailable.getClass().getSimpleName());
        }
    }
}

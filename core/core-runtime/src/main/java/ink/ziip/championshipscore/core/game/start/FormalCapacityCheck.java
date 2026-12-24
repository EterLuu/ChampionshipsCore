package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.FormalCapacity;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;

import java.util.Collection;
import java.util.function.Consumer;

/** Roster size is based on registration, including disconnected members. */
public record FormalCapacityCheck(int teams, int largest, int players) {
    public static FormalCapacityCheck roster(Collection<ChampionshipTeam> teams) {
        int largest = 0, total = 0;
        for (var team : teams) {
            int count = team.getMembers().size();
            largest = Math.max(largest, count);
            total += count;
        }
        return new FormalCapacityCheck(teams.size(), largest, total);
    }

    public record Assessment(ArenaSelection arenas, FormalCapacity capacity, String warning) {
        public boolean fits() {
            return warning == null;
        }

        public void require(RuntimePlugin plugin, Consumer<String> override) {
            if (fits()) return;
            if (override == null) throw new IllegalArgumentException(warning);
            String text = "WARNING explicit map override " + warning;
            plugin.getLogger().warning(text);
            override.accept(text);
        }
    }

    public Assessment assess(
            ArenaSlotManager<?, ?> manager,
            GameTypeEnum game,
            String map,
            ArenaSelection requested) {
        var config = manager.getMapConfig(map);
        if (config == null)
            throw new IllegalArgumentException("Missing map " + game.name() + "/" + map);
        ArenaSelection arenas = requested;
        FormalCapacity capacity;
        if (game.internalArenas()) {
            var pool = manager.getMapInstances(map);
            if (pool.isEmpty()) throw new IllegalArgumentException("No arena for " + map);
            var slot = pool.getFirst();
            boolean lanes = slot.subArenaPolicy() == SubArenaPolicy.TEAM_LANE;
            var selected =
                    SubArenaSupport.resolve(
                            slot, requested, lanes ? Math.min(teams, slot.subArenaCount()) : teams);
            SubArenaSupport.validate(
                    slot, selected, lanes ? Math.min(teams, selected.size()) : teams);
            capacity = config.formalCapacity(selected);
            arenas = ArenaSelection.explicit(selected);

        } else if (game.pairedCopies()) {
            int copies =
                    requested.isExplicit()
                            ? requested.indices().size()
                            : manager.getMapInstances(map).size();
            capacity = config.formalCapacity(copies);
            if (capacity.maxTeams() > copies * 2)
                capacity =
                        new FormalCapacity(
                                copies * 2,
                                capacity.maxTeamSize(),
                                capacity.maxPlayers(),
                                "replication.count");
        } else capacity = config.formalCapacity(1);
        String warning =
                capacity.fits(teams, largest, players)
                        ? null
                        : "game="
                                + game.name()
                                + " map="
                                + map
                                + " requiredTeams="
                                + teams
                                + " requiredPlayers="
                                + players
                                + " maxTeamSize="
                                + largest
                                + " capacity="
                                + capacity;
        return new Assessment(arenas, capacity, warning);
    }
}

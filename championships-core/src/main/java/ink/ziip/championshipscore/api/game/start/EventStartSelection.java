package ink.ziip.championshipscore.api.game.start;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.List;
import java.util.Objects;

/** Immutable, validated start plan. Each entry is the registration name used for that round. */
public record EventStartSelection(
        GameTypeEnum game, List<String> maps, List<ChampionshipTeam> teams, ArenaSelection arenas) {
    public EventStartSelection {
        Objects.requireNonNull(game);
        Objects.requireNonNull(arenas);
        maps = List.copyOf(maps);
        if (maps.isEmpty()) throw new IllegalArgumentException("No rounds for " + game.name());
        teams = List.copyOf(teams);
    }

    public boolean usesMap(String name) {
        return maps.stream().anyMatch(name::equalsIgnoreCase);
    }
}

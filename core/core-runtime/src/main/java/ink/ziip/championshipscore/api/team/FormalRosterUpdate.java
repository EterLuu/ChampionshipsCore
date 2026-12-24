package ink.ziip.championshipscore.api.team;

import ink.ziip.championshipscore.core.team.entry.FormalTeamSnapshot;

import java.util.*;
import java.util.function.Predicate;

/** A database reconciliation may not replace a live team or move one of its members elsewhere. */
record FormalRosterUpdate(List<ChampionshipTeam> remove, List<FormalTeamSnapshot> apply) {
    static FormalRosterUpdate plan(
            Collection<ChampionshipTeam> current,
            List<FormalTeamSnapshot> incoming,
            Predicate<ChampionshipTeam> occupied,
            Set<String> pendingNames,
            Set<String> pendingColors) {
        Set<Integer> held = new HashSet<>();
        Set<String> names = new HashSet<>(pendingNames);
        Set<String> colors = new HashSet<>(pendingColors);
        Set<UUID> players = new HashSet<>();
        List<Side> sides = new ArrayList<>();
        for (var team : current) {
            if (occupied.test(team)) held.add(team.getId());
            sides.add(
                    new Side(team.getId(), team.getName(), team.getColorName(), team.getMembers()));
        }
        for (var team : incoming)
            sides.add(new Side(team.id(), team.name(), team.colorName(), team.members().keySet()));

        // Renames, colour swaps and transfers can link more than two teams. Defer both
        // sides of each affected change until the next reconciliation. Independent teams proceed.
        boolean expanded;
        do {
            expanded = false;
            for (var it = sides.iterator(); it.hasNext(); ) {
                var side = it.next();
                if (!held.contains(side.id)
                        && !names.contains(side.name)
                        && !colors.contains(side.color)
                        && Collections.disjoint(players, side.members)) continue;
                held.add(side.id);
                names.add(side.name);
                colors.add(side.color);
                players.addAll(side.members);
                it.remove();
                expanded = true;
            }
        } while (expanded);

        Map<Integer, FormalTeamSnapshot> available = new LinkedHashMap<>();
        for (var team : incoming) if (!held.contains(team.id())) available.put(team.id(), team);
        var remove =
                current.stream()
                        .filter(team -> !held.contains(team.getId()))
                        .filter(team -> !sameTeam(team, available.get(team.getId())))
                        .toList();
        return new FormalRosterUpdate(remove, List.copyOf(available.values()));
    }

    private static boolean sameTeam(ChampionshipTeam team, FormalTeamSnapshot next) {
        return next != null
                && team.getName().equals(next.name())
                && team.getColorName().equals(next.colorName())
                && team.getColorCode().equals(next.colorCode())
                && team.getEntrantKind() == next.entrantKind();
    }

    private record Side(int id, String name, String color, Set<UUID> members) {
        Side {
            name = name.toLowerCase(Locale.ROOT);
            color = color.toLowerCase(Locale.ROOT);
        }
    }
}

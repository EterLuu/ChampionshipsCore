package ink.ziip.championshipscore.core.game.session;

import org.bukkit.scoreboard.Team;

import java.util.*;

/** Main-thread, shared by simultaneous admissions using the same native team. */
public final class PresentationLease implements AutoCloseable {
    private record Rule(Team.OptionStatus original, Set<PresentationLease> owners) {}

    private static final Map<Team, Rule> rules = new HashMap<>();
    private final Set<Team> held = new HashSet<>();
    private boolean closed;

    public void disableCollision(Team team) {
        if (closed || team == null || !held.add(team)) return;
        var current = team.getOption(Team.Option.COLLISION_RULE);
        rules.computeIfAbsent(team, k -> new Rule(current, new HashSet<>())).owners.add(this);
        if (current != Team.OptionStatus.NEVER)
            team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        for (var team : held) {
            Rule rule = rules.get(team);
            if (rule == null || !rule.owners.remove(this) || !rule.owners.isEmpty()) continue;
            rules.remove(team);
            try {
                var board = team.getScoreboard();
                if (board != null
                        && team.equals(board.getTeam(team.getName()))
                        && rule.original != Team.OptionStatus.NEVER
                        && team.getOption(Team.Option.COLLISION_RULE) == Team.OptionStatus.NEVER)
                    team.setOption(Team.Option.COLLISION_RULE, rule.original);
            } catch (IllegalStateException removed) {
                // Transient team already unregistered by its owner.
            }
        }
        held.clear();
    }
}

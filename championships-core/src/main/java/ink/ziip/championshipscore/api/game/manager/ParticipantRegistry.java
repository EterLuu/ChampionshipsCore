package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.presence.ActorPresence;
import ink.ziip.championshipscore.api.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Atomic roster ownership. Never call Bukkit or a game hook while holding the registry lock. */
final class ParticipantRegistry {
    enum Exit {
        FINISHED,
        NEXT_ROUND,
        ROLLBACK
    }

    /** Identity matters even if the same slot admits the same roster twice. */
    static final class Admission {
        private final BaseGameInstance instance;
        private final Set<ChampionshipTeam> teams;
        private final Set<UUID> roster;
        private Map<UUID, ActorPresence> inherited = Map.of();

        private Admission(
                BaseGameInstance instance,
                Collection<ChampionshipTeam> teams,
                Collection<UUID> roster) {
            this.instance = instance;
            this.teams = Set.copyOf(teams);
            this.roster = Set.copyOf(roster);
        }

        BaseGameInstance previous(UUID id) {
            var hold = inherited.get(id);
            return hold == null ? null : hold.area();
        }
    }

    final ActorPresenceRegistry presence = new ActorPresenceRegistry();
    private final Map<BaseGameInstance, Admission> active = new IdentityHashMap<>();
    private final Map<ChampionshipTeam, Admission> teams = new HashMap<>();

    synchronized boolean teamBusy(ChampionshipTeam team) {
        return teams.containsKey(team);
    }

    synchronized BaseGameInstance activeTeamArea(ChampionshipTeam team) {
        Admission owner = teams.get(team);
        return owner == null ? null : owner.instance;
    }

    synchronized BaseGameInstance teamArea(ChampionshipTeam team) {
        BaseGameInstance current = activeTeamArea(team);
        if (current != null) return current;
        for (UUID id : team.getMembers()) {
            var held = waitingArea(id);
            if (held != null) return held;
        }
        return null;
    }

    synchronized BaseGameInstance playerArea(UUID id) {
        var p = presence.presenceOf(id);
        return p.competitor() ? p.area() : null;
    }

    synchronized BaseGameInstance waitingArea(UUID id) {
        var p = presence.presenceOf(id);
        return p.role() == ActorPresence.Role.HELD_INTERMISSION ? p.area() : null;
    }

    /** A hold survives the old run's reset, but not a new admission (even to the same map). */
    synchronized BooleanSupplier captureHold(UUID id, BaseGameInstance area) {
        var expected = presence.presenceOf(id);
        if (expected.role() != ActorPresence.Role.HELD_INTERMISSION || expected.area() != area)
            return null;
        return () -> ownsHold(id, expected);
    }

    private synchronized boolean ownsHold(UUID id, ActorPresence expected) {
        return presence.presenceOf(id) == expected && !active.containsKey(expected.area());
    }

    synchronized boolean unavailable(
            UUID id, GameTypeEnum game, GameRunMode mode, boolean introduction) {
        return presence.unavailable(id, game, mode, introduction);
    }

    synchronized Admission current(BaseGameInstance instance) {
        return active.get(instance);
    }

    synchronized Admission claim(
            BaseGameInstance instance,
            Collection<ChampionshipTeam> lineup,
            Collection<UUID> roster,
            boolean introduction) {
        Admission admission = new Admission(instance, lineup, roster);
        if (active.containsKey(instance)
                || admission.teams.size() != lineup.size()
                || admission.roster.size() != roster.size()
                || admission.teams.stream().anyMatch(teams::containsKey))
            throw new IllegalStateException("Instance or team already reserved");
        admission.inherited = presence.claim(instance, admission.roster, introduction);
        active.put(instance, admission);
        for (var team : admission.teams) teams.put(team, admission);
        return admission;
    }

    synchronized Set<UUID> detach(Admission admission, Collection<UUID> ids) {
        if (admission == null || active.get(admission.instance) != admission) return Set.of();
        return presence.release(admission.instance, ids, false, Map.of());
    }

    Set<UUID> release(Admission admission, Exit exit) {
        return release(admission, exit, Set.of());
    }

    synchronized Set<UUID> release(Admission admission, Exit exit, Set<UUID> pendingQueue) {
        if (admission == null || active.get(admission.instance) != admission) return Set.of();
        Map<UUID, ActorPresence> restore = Map.of();
        if (exit == Exit.ROLLBACK) restore = admission.inherited;
        else if (exit == Exit.FINISHED && !pendingQueue.isEmpty()) {
            // Cancellation can remove one party before the worker acknowledges the stop.
            restore = new HashMap<>(admission.inherited);
            restore.entrySet()
                    .removeIf(
                            entry ->
                                    entry.getValue().queuedGame() == null
                                            || !pendingQueue.contains(entry.getKey()));
        }
        active.remove(admission.instance);
        for (var team : admission.teams) teams.remove(team, admission);
        return presence.release(
                admission.instance, admission.roster, exit == Exit.NEXT_ROUND, restore);
    }

    synchronized Map<UUID, BaseGameInstance> endEvent(GameTypeEnum game) {
        return presence.endEvent(game);
    }

    synchronized void clear() {
        active.clear();
        presence.clearMatches();
        teams.clear();
    }
}

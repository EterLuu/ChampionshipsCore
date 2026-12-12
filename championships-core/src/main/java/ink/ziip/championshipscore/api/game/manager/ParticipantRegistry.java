package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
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
        private final Map<UUID, Hold> inherited = new HashMap<>();

        private Admission(
                BaseGameInstance instance,
                Collection<ChampionshipTeam> teams,
                Collection<UUID> roster) {
            this.instance = instance;
            this.teams = Set.copyOf(teams);
            this.roster = Set.copyOf(roster);
        }

        BaseGameInstance previous(UUID id) {
            Hold hold = inherited.get(id);
            return hold == null ? null : hold.instance();
        }
    }

    private record Hold(BaseGameInstance instance, GameRunMode mode) {
        boolean allows(GameTypeEnum game, GameRunMode requested, boolean introduction) {
            return !introduction
                    && mode == requested
                    && (mode == GameRunMode.EVENT || mode == GameRunMode.TEST_EVENT)
                    && instance.getGameTypeEnum() == game;
        }
    }

    private final Map<BaseGameInstance, Admission> active = new IdentityHashMap<>();
    private final Map<ChampionshipTeam, Admission> teams = new HashMap<>();
    private final Map<UUID, Admission> players = new HashMap<>();
    private final Map<UUID, Hold> waiting = new HashMap<>();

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
            Hold hold = waiting.get(id);
            if (hold != null) return hold.instance();
        }
        return null;
    }

    synchronized BaseGameInstance playerArea(UUID id) {
        Admission owner = players.get(id);
        return owner == null ? null : owner.instance;
    }

    synchronized BaseGameInstance waitingArea(UUID id) {
        Hold hold = waiting.get(id);
        return hold == null ? null : hold.instance();
    }

    /** A hold survives the old run's reset, but not a new admission (even to the same map). */
    synchronized BooleanSupplier captureHold(UUID id, BaseGameInstance area) {
        Hold expected = waiting.get(id);
        if (expected == null || expected.instance() != area) return null;
        return () -> ownsHold(id, expected);
    }

    private synchronized boolean ownsHold(UUID id, Hold expected) {
        return waiting.get(id) == expected && !active.containsKey(expected.instance());
    }

    synchronized boolean unavailable(
            UUID id, GameTypeEnum game, GameRunMode mode, boolean introduction) {
        Hold hold = waiting.get(id);
        return players.containsKey(id) || (hold != null && !hold.allows(game, mode, introduction));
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
        for (UUID id : admission.roster)
            if (unavailable(id, instance.getGameTypeEnum(), instance.getRunMode(), introduction))
                throw new IllegalStateException("Player already reserved: " + id);

        active.put(instance, admission);
        for (ChampionshipTeam team : admission.teams) teams.put(team, admission);
        for (UUID id : admission.roster) {
            Hold hold = waiting.remove(id);
            if (hold != null) admission.inherited.put(id, hold);
            players.put(id, admission);
        }
        return admission;
    }

    synchronized Set<UUID> detach(Admission admission, Collection<UUID> ids) {
        if (admission == null || active.get(admission.instance) != admission) return Set.of();
        Set<UUID> removed = new LinkedHashSet<>();
        for (UUID id : ids) if (players.remove(id, admission)) removed.add(id);
        return removed;
    }

    synchronized Set<UUID> release(Admission admission, Exit exit) {
        if (admission == null || active.get(admission.instance) != admission) return Set.of();
        Set<UUID> released = detach(admission, admission.roster);
        active.remove(admission.instance);
        for (ChampionshipTeam team : admission.teams) teams.remove(team, admission);
        if (exit == Exit.NEXT_ROUND) {
            Hold hold = new Hold(admission.instance, admission.instance.getRunMode());
            for (UUID id : released) waiting.put(id, hold);
        } else if (exit == Exit.ROLLBACK) {
            for (UUID id : released) {
                Hold hold = admission.inherited.get(id);
                if (hold != null) waiting.put(id, hold);
            }
        }
        return released;
    }

    synchronized Map<UUID, BaseGameInstance> endEvent(GameTypeEnum game) {
        Map<UUID, BaseGameInstance> released = new LinkedHashMap<>();
        waiting.forEach(
                (id, hold) -> {
                    if (hold.mode() == GameRunMode.EVENT
                            && hold.instance().getGameTypeEnum() == game)
                        released.put(id, hold.instance());
                });
        waiting.keySet().removeAll(released.keySet());
        return released;
    }

    synchronized void clear() {
        active.clear();
        players.clear();
        teams.clear();
        waiting.clear();
    }
}

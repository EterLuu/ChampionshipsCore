package ink.ziip.championshipscore.minehunt.rules.replay;

import ink.ziip.championshipscore.minehunt.rules.MineHuntRole;
import ink.ziip.championshipscore.minehunt.rules.MineHuntWinReason;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Final roster and outcomes. All aggregate scores are checked against the frozen factions. */
public record MineHuntSettlement(
        MineHuntRole winner, MineHuntWinReason reason, long elapsedMillis, Map<UUID, Stats> stats) {
    public enum Elimination {
        NONE,
        HUNTER,
        ENVIRONMENT,
        FORFEIT,
        DISCONNECT_TIMEOUT
    }

    public record Stats(
            MineHuntRole role,
            int hunterEliminations,
            int runnerKills,
            Elimination elimination,
            UUID eliminatedBy) {
        public Stats {
            Objects.requireNonNull(role);
            Objects.requireNonNull(elimination);
            if (hunterEliminations < 0
                    || runnerKills < 0
                    || (eliminatedBy != null) != (elimination == Elimination.HUNTER)
                    || (role == MineHuntRole.RUNNER && hunterEliminations != 0)
                    || (role == MineHuntRole.HUNTER
                            && (runnerKills != 0
                                    || elimination != Elimination.NONE
                                            && elimination != Elimination.FORFEIT
                                            && elimination != Elimination.DISCONNECT_TIMEOUT)))
                throw new IllegalArgumentException("Invalid MineHunt combat statistics");
        }

        String encode() {
            return role
                    + ","
                    + hunterEliminations
                    + ","
                    + runnerKills
                    + ","
                    + elimination
                    + ","
                    + (eliminatedBy == null ? "" : eliminatedBy);
        }

        static Stats decode(String value) {
            var fields = value.split(",", -1);
            if (fields.length != 5)
                throw new IllegalArgumentException("Malformed MineHunt combat statistics");
            return new Stats(
                    MineHuntRole.valueOf(fields[0]),
                    Integer.parseInt(fields[1]),
                    Integer.parseInt(fields[2]),
                    Elimination.valueOf(fields[3]),
                    fields[4].isEmpty() ? null : UUID.fromString(fields[4]));
        }
    }

    public MineHuntSettlement {
        Objects.requireNonNull(reason);
        stats = Map.copyOf(stats);
        int runners = 0, hunters = 0;
        boolean possibleLastRunner = false;
        var credited = new HashMap<UUID, Integer>();
        for (var s : stats.values()) {
            if (s.elimination == Elimination.NONE) {
                if (s.role == MineHuntRole.RUNNER) runners++;
                else hunters++;
            }
            if (s.eliminatedBy != null) {
                var killer = stats.get(s.eliminatedBy);
                if (killer == null || killer.role != MineHuntRole.HUNTER)
                    throw new IllegalArgumentException("Invalid elimination credit");
                credited.merge(s.eliminatedBy, 1, Integer::sum);
                // A final kill ends the match before its hunter could leave.
                if (killer.elimination == Elimination.NONE) possibleLastRunner = true;
            } else if (s.role == MineHuntRole.RUNNER && s.elimination != Elimination.NONE) {
                possibleLastRunner = true;
            }
        }
        for (var entry : stats.entrySet())
            if (entry.getValue().hunterEliminations != credited.getOrDefault(entry.getKey(), 0))
                throw new IllegalArgumentException("Hunter credit mismatch");
        if (elapsedMillis < 0
                || stats.values().stream().map(Stats::role).distinct().count() != 2
                || !switch (reason) {
                    case DRAGON_SLAIN ->
                            runners > 0 && hunters > 0 && winner == MineHuntRole.RUNNER;
                    case RUNNERS_ELIMINATED ->
                            runners == 0
                                    && hunters > 0
                                    && winner == MineHuntRole.HUNTER
                                    && possibleLastRunner;
                    case HUNTERS_FORFEITED ->
                            runners > 0 && hunters == 0 && winner == MineHuntRole.RUNNER;
                }) throw new IllegalArgumentException("Invalid MineHunt outcome");
    }

    public long dragonSlainMillis() {
        return reason == MineHuntWinReason.DRAGON_SLAIN ? elapsedMillis : 0L;
    }

    private SortedMap<String, String> fields() {
        var fields = new TreeMap<String, String>();
        fields.put("winningFaction", winner.name());
        fields.put("winReason", reason.name());
        fields.put("elapsedMillis", Long.toString(elapsedMillis));
        fields.put("dragonSlainMillis", Long.toString(dragonSlainMillis()));
        stats.forEach((id, s) -> fields.put("stats." + id, s.encode()));
        return fields;
    }

    private static String digest(SortedMap<String, String> values) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            values.forEach(
                    (key, value) ->
                            digest.update(
                                    (key + "=" + value + "\n")
                                            .getBytes(StandardCharsets.US_ASCII)));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public String resultHash() {
        return digest(fields());
    }

    public Map<String, String> attributes() {
        var fields = fields();
        fields.put("resultHash", digest(fields));
        return Map.copyOf(fields);
    }

    /** Checks all covered fields, allowing the transport to append unrelated lifecycle metadata. */
    public static MineHuntSettlement fromAttributes(
            Map<String, String> attributes, Set<UUID> runners, Set<UUID> hunters) {
        var scores = new HashMap<UUID, Stats>();
        if (!Collections.disjoint(runners, hunters))
            throw new IllegalArgumentException("Overlapping factions");
        for (var entry : attributes.entrySet()) {
            if (!entry.getKey().startsWith("stats.")) continue;
            var id = UUID.fromString(entry.getKey().substring("stats.".length()));
            var stats = Stats.decode(entry.getValue());
            if (!(stats.role == MineHuntRole.RUNNER ? runners : hunters).contains(id)
                    || scores.put(id, stats) != null)
                throw new IllegalArgumentException("Unexpected player or role");
        }
        if (scores.size() != runners.size() + hunters.size())
            throw new IllegalArgumentException("Missing player statistics");
        var result =
                new MineHuntSettlement(
                        MineHuntRole.valueOf(attributes.getOrDefault("winningFaction", "")),
                        MineHuntWinReason.valueOf(attributes.getOrDefault("winReason", "")),
                        Long.parseLong(attributes.getOrDefault("elapsedMillis", "")),
                        scores);
        if (!attributes.entrySet().containsAll(result.attributes().entrySet()))
            throw new IllegalArgumentException("Invalid MineHunt result proof");
        return result;
    }
}

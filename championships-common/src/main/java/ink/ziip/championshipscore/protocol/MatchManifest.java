package ink.ziip.championshipscore.protocol;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Complete immutable input required to prepare and replay one Bingo match. */
public record MatchManifest(
        int protocolVersion,
        UUID matchId,
        long epoch,
        long createdAtEpochMilli,
        String workerId,
        MatchRunMode runMode,
        int durationSeconds,
        long cardSeed,
        String configHash,
        BingoScoringRules scoring,
        BingoRuntimeRules runtimeRules,
        BingoDeck deck,
        List<TeamSnapshot> teams,
        List<PlayerSnapshot> participants,
        String presentationBundleId) {
    public MatchManifest(
            int protocolVersion,
            UUID matchId,
            long epoch,
            long createdAtEpochMilli,
            String workerId,
            MatchRunMode runMode,
            int durationSeconds,
            long cardSeed,
            String configHash,
            BingoScoringRules scoring,
            BingoRuntimeRules runtimeRules,
            BingoDeck deck,
            List<TeamSnapshot> teams,
            List<PlayerSnapshot> participants) {
        this(
                protocolVersion,
                matchId,
                epoch,
                createdAtEpochMilli,
                workerId,
                runMode,
                durationSeconds,
                cardSeed,
                configHash,
                scoring,
                runtimeRules,
                deck,
                teams,
                participants,
                null);
    }

    public MatchManifest withPresentation(String id, Map<String, String> messages) {
        var r = runtimeRules;
        var updated =
                new BingoRuntimeRules(
                        r.start(),
                        r.showIntroduction(),
                        r.introductionSeconds(),
                        r.introductionRules(),
                        r.introductionMode(),
                        r.introductionSpawn(),
                        r.spectatorSpawn(),
                        new BingoPresentation(messages));
        return new MatchManifest(
                protocolVersion,
                matchId,
                epoch,
                createdAtEpochMilli,
                workerId,
                runMode,
                durationSeconds,
                cardSeed,
                configHash,
                scoring,
                updated,
                deck,
                teams,
                participants,
                id);
    }

    public MatchManifest {
        ProtocolVersion.requireSupported(protocolVersion);
        if (presentationBundleId != null
                && (protocolVersion == ProtocolVersion.LEGACY
                        || !presentationBundleId.matches("[a-f0-9]{64}")))
            throw new IllegalArgumentException("Invalid presentation bundle id");
        ProtocolSupport.required(matchId, "matchId");
        if (epoch < 1) throw new IllegalArgumentException("epoch must be positive");
        if (createdAtEpochMilli < 1)
            throw new IllegalArgumentException("createdAtEpochMilli must be positive");
        workerId = ProtocolSupport.nonBlank(workerId, "workerId");
        ProtocolSupport.required(runMode, "runMode");
        if (durationSeconds < 1)
            throw new IllegalArgumentException("durationSeconds must be positive");
        configHash = ProtocolSupport.nonBlank(configHash, "configHash");
        ProtocolSupport.required(scoring, "scoring");
        ProtocolSupport.required(runtimeRules, "runtimeRules");
        ProtocolSupport.required(deck, "deck");
        teams = ProtocolSupport.immutableList(teams, "teams");
        participants = ProtocolSupport.immutableList(participants, "participants");

        Map<Integer, TeamSnapshot> teamById = new HashMap<>();
        Set<UUID> rosterMembers = new HashSet<>();
        for (TeamSnapshot team : teams) {
            if (teamById.put(team.id(), team) != null) {
                throw new IllegalArgumentException("team ids must be unique: " + team.id());
            }
            for (UUID member : team.members()) {
                if (!rosterMembers.add(member)) {
                    throw new IllegalArgumentException(
                            "a member cannot belong to multiple frozen teams: " + member);
                }
            }
        }
        Set<UUID> participantIds = new HashSet<>();
        for (PlayerSnapshot participant : participants) {
            if (!participantIds.add(participant.uuid())) {
                throw new IllegalArgumentException(
                        "participant UUIDs must be unique: " + participant.uuid());
            }
            if (participant.teamId() != null && !teamById.containsKey(participant.teamId())) {
                throw new IllegalArgumentException(
                        "participant references unknown team: " + participant.teamId());
            }
            if (participant.role() == ParticipantRole.PLAYER
                    && !teamById.get(participant.teamId()).members().contains(participant.uuid())) {
                throw new IllegalArgumentException(
                        "participant is not present in the frozen team membership");
            }
        }
        deck.validate(scoring, durationSeconds, teamById.keySet(), participants);
    }

    public boolean requiresArrival(PlayerSnapshot player, boolean retained) {
        return player.role() == ParticipantRole.PLAYER
                && (player.requiredAtStart()
                        || retained && (runMode.test() || runMode == MatchRunMode.DAILY));
    }

    public Map<Integer, TeamSnapshot> teamsById() {
        Map<Integer, TeamSnapshot> result = new HashMap<>();
        teams.forEach(team -> result.put(team.id(), team));
        return Map.copyOf(result);
    }
}

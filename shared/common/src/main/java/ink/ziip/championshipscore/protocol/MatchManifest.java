package ink.ziip.championshipscore.protocol;

import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoManifestPayload;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntManifestPayload;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldBorderSpec;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Complete immutable input required to prepare and replay one world match. */
public record MatchManifest(
        int protocolVersion,
        UUID matchId,
        long epoch,
        long createdAtEpochMilli,
        String workerId,
        MatchRunMode runMode,
        int durationSeconds,
        String configHash,
        ManifestPayload payload,
        WorldBorderSpec worldBorder,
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
            List<PlayerSnapshot> participants,
            String presentationBundleId) {
        this(
                protocolVersion,
                matchId,
                epoch,
                createdAtEpochMilli,
                workerId,
                runMode,
                durationSeconds,
                configHash,
                new BingoManifestPayload(cardSeed, scoring, runtimeRules, deck),
                WorldBorderSpec.defaults(GameType.BINGO),
                teams,
                participants,
                presentationBundleId);
    }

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

    public GameType gameType() {
        return payload.gameType();
    }

    public String slotId() {
        return gameType().slotId();
    }

    public ClockPolicy clockPolicy() {
        return gameType().clockPolicy();
    }

    private BingoManifestPayload bingo() {
        if (payload instanceof BingoManifestPayload bingo) return bingo;
        throw new IllegalStateException("Expected a Bingo manifest");
    }

    public long cardSeed() {
        return bingo().cardSeed();
    }

    public BingoScoringRules scoring() {
        return bingo().scoring();
    }

    public BingoRuntimeRules runtimeRules() {
        return bingo().runtimeRules();
    }

    public BingoDeck deck() {
        return bingo().deck();
    }

    public MatchManifest withPresentation(String id, Map<String, String> messages) {
        return new MatchManifest(
                protocolVersion,
                matchId,
                epoch,
                createdAtEpochMilli,
                workerId,
                runMode,
                durationSeconds,
                configHash,
                payload.withMessages(messages),
                worldBorder,
                teams,
                participants,
                id);
    }

    public MatchManifest withWorldBorder(WorldBorderSpec spec) {
        return new MatchManifest(
                protocolVersion,
                matchId,
                epoch,
                createdAtEpochMilli,
                workerId,
                runMode,
                durationSeconds,
                configHash,
                payload,
                spec,
                teams,
                participants,
                presentationBundleId);
    }

    public MatchManifest {
        ProtocolSupport.required(payload, "payload").gameType().requireVersion(protocolVersion);
        ProtocolSupport.required(worldBorder, "worldBorder");
        if (protocolVersion < ProtocolVersion.WORLD_GAMES
                && !worldBorder.equals(WorldBorderSpec.defaults(GameType.BINGO)))
            throw new IllegalArgumentException("Legacy frames cannot represent custom borders");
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
        if (payload.gameType().clockPolicy() == ClockPolicy.ELAPSED
                ? durationSeconds != 0
                : durationSeconds < 1)
            throw new IllegalArgumentException("Duration must match the clock policy");
        configHash = ProtocolSupport.nonBlank(configHash, "configHash");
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
        switch (payload) {
            case BingoManifestPayload bingo ->
                    bingo.deck()
                            .validate(
                                    bingo.scoring(),
                                    durationSeconds,
                                    teamById.keySet(),
                                    participants);
            case MineHuntManifestPayload hunt -> {
                if (runMode != MatchRunMode.DAILY)
                    throw new IllegalArgumentException("MineHunt is DAILY only");
                var players = new HashSet<UUID>();
                for (var participant : participants)
                    if (participant.role() == ParticipantRole.PLAYER)
                        players.add(participant.uuid());
                if (!players.containsAll(hunt.runners()) || players.size() <= hunt.runners().size())
                    throw new IllegalArgumentException("Invalid MineHunt factions");
                players.removeAll(hunt.runners());
                if (!hunt.hunters().isEmpty() && !players.equals(hunt.hunters()))
                    throw new IllegalArgumentException("Hunter list does not match roster");
                if (teams.size() != 2
                        || teams.stream()
                                .noneMatch(t -> Set.copyOf(t.members()).equals(hunt.runners()))
                        || teams.stream().noneMatch(t -> Set.copyOf(t.members()).equals(players)))
                    throw new IllegalArgumentException("MineHunt requires a team per faction");
                if (hunt.hunters().isEmpty())
                    payload =
                            new MineHuntManifestPayload(
                                    hunt.settings(), hunt.runners(), players, hunt.messages());
            }
            default -> throw new IllegalArgumentException("Unsupported world game payload");
        }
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

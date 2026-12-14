package ink.ziip.championshipscore.api.game.spi.bingo;

import ink.ziip.championshipscore.api.test.TestSessionManager;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** The facts needed to release a Worker, even after the owning GameRun has disappeared. */
public record RemoteBingoReservation(
        Key key, String workerId, List<PlayerSnapshot> testParticipants) {
    public record Key(UUID matchId, long epoch) {}

    public RemoteBingoReservation {
        testParticipants = List.copyOf(testParticipants);
    }

    public static RemoteBingoReservation from(MatchManifest manifest) {
        return new RemoteBingoReservation(
                new Key(manifest.matchId(), manifest.epoch()),
                manifest.workerId(),
                manifest.runMode().test() ? manifest.participants() : List.of());
    }

    /** Recheck leases on each retry. Natural test rounds still need the return route. */
    public MatchCommand abortCommand(String reason, TestSessionManager sessions) {
        var attributes = new HashMap<String, String>();
        attributes.put("reason", reason);
        attributes.put("workerId", workerId);
        if (!testParticipants.isEmpty()) {
            var revoked =
                    testParticipants.stream()
                            .filter(
                                    player ->
                                            sessions.requiresTestDisconnect(
                                                    player.username(), player.uuid()))
                            .map(player -> player.uuid().toString())
                            .collect(Collectors.joining(","));
            attributes.put("disconnectPlayers", revoked);
        }
        return MatchMessages.command(
                key.matchId(), key.epoch(), MatchCommandType.ABORT, attributes, Clock.systemUTC());
    }
}

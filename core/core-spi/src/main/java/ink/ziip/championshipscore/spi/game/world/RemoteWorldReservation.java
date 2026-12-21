package ink.ziip.championshipscore.spi.game.world;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.spi.test.TestSessionManager;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** The facts needed to release a Worker, even after the owning GameRun has disappeared. */
public record RemoteWorldReservation(
        Key key, String workerId, String slotId, List<PlayerSnapshot> testParticipants) {
    public RemoteWorldReservation(Key key, String workerId, List<PlayerSnapshot> testParticipants) {
        this(key, workerId, GameType.BINGO.slotId(), testParticipants);
    }

    public record Route(String workerId, String slotId) {
        public Route {
            if (workerId == null || workerId.isBlank())
                throw new IllegalArgumentException("Missing worker");
            GameType.fromSlot(slotId);
        }
    }

    public Route route() {
        return new Route(workerId, slotId);
    }

    public record Key(UUID matchId, long epoch) {}

    public RemoteWorldReservation {
        GameType.fromSlot(slotId);
        if (workerId == null || workerId.isBlank())
            throw new IllegalArgumentException("Missing worker");
        testParticipants = List.copyOf(testParticipants);
    }

    public static RemoteWorldReservation from(MatchManifest manifest) {
        return new RemoteWorldReservation(
                new Key(manifest.matchId(), manifest.epoch()),
                manifest.workerId(),
                manifest.slotId(),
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
                        key.matchId(),
                        key.epoch(),
                        MatchCommandType.ABORT,
                        attributes,
                        Clock.systemUTC())
                .withSlot(slotId);
    }
}

package ink.ziip.championshipscore.api.game.bingo.execution;

import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchMessages;
import ink.ziip.championshipscore.protocol.ParticipantRole;
import ink.ziip.championshipscore.protocol.PlayerSnapshot;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Live player admissions only. The immutable manifest remains the scoring authority. */
final class RemoteBingoSeats {
    private final MatchManifest manifest;
    private final Map<UUID, Seat> players = new LinkedHashMap<>();
    private final ArrayDeque<MatchCommand> removals = new ArrayDeque<>();

    private static final class Seat {
        final PlayerSnapshot player;
        boolean retained;
        boolean arrived;

        Seat(PlayerSnapshot player) {
            this.player = player;
        }
    }

    RemoteBingoSeats(MatchManifest manifest) {
        this.manifest = manifest;
        for (var player : manifest.participants())
            if (player.role() == ParticipantRole.PLAYER)
                players.put(player.uuid(), new Seat(player));
    }

    synchronized boolean active(UUID id) {
        return players.containsKey(id);
    }

    synchronized boolean withdrawn(UUID id) {
        return !active(id)
                && manifest.participants().stream()
                        .anyMatch(
                                player ->
                                        player.role() == ParticipantRole.PLAYER
                                                && player.uuid().equals(id));
    }

    synchronized void retain(UUID id) {
        var seat = players.get(id);
        if (seat != null) seat.retained = true;
    }

    synchronized boolean route(PlayerSnapshot player) {
        var seat = players.get(player.uuid());
        return player.role() == ParticipantRole.SPECTATOR || seat != null && !seat.retained;
    }

    synchronized void arrive(UUID id) {
        var seat = players.get(id);
        if (seat != null) seat.arrived = true;
    }

    synchronized boolean required(PlayerSnapshot player) {
        var seat = players.get(player.uuid());
        return seat != null && manifest.requiresArrival(seat.player, seat.retained);
    }

    synchronized List<UUID> pending() {
        return players.values().stream()
                .filter(seat -> !seat.arrived && required(seat.player))
                .map(seat -> seat.player.uuid())
                .toList();
    }

    synchronized boolean ready() {
        return !players.isEmpty() && removals.isEmpty() && pending().isEmpty();
    }

    /**
     * Stop new routes immediately. Keep the original command until its ordered publication
     * succeeds.
     */
    synchronized void withdraw(Set<UUID> ids) {
        String joined =
                ids.stream()
                        .filter(players::containsKey)
                        .map(UUID::toString)
                        .sorted()
                        .collect(Collectors.joining(","));
        if (joined.isEmpty()) return;
        var command =
                MatchMessages.command(
                        manifest.matchId(),
                        manifest.epoch(),
                        MatchCommandType.REMOVE_PARTICIPANTS,
                        Map.of("players", joined),
                        Clock.systemUTC());
        players.keySet().removeAll(ids);
        removals.addLast(command);
    }

    synchronized MatchCommand nextRemoval() {
        return removals.peekFirst();
    }

    synchronized void published() {
        removals.removeFirst();
    }
}

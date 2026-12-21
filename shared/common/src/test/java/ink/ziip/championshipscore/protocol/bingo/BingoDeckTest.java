package ink.ziip.championshipscore.protocol.bingo;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.bingo.rules.RemixSchedule;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

class BingoDeckTest {
    private final UUID player = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();
    private final List<BingoTaskSpec> base = card("base");
    private final BingoRuntimeRules runtime =
            new BingoRuntimeRules(
                    new BingoStartRules(5, 5, 64, 0, 16, 0, List.of()),
                    false,
                    45,
                    List.of(),
                    BingoIntroductionMode.ADVENTURE,
                    null,
                    null,
                    new WorldMatchPresentation(java.util.Map.of()));

    private List<BingoTaskSpec> card(String id) {
        return List.of(new BingoTaskSpec(0, id, "item", Map.of("material", "STONE")));
    }

    private BingoScoringRules rules(BingoRemix remix) {
        return new BingoScoringRules(
                1,
                List.of(1),
                0,
                0,
                0,
                new BingoVariantRules(BingoMode.POINTS, BingoDifficulty.NORMAL, 1, remix));
    }

    private MatchManifest manifest(BingoDeck deck, BingoRemix remix) {
        var scoring = rules(remix);
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "worker",
                MatchRunMode.TEST,
                480,
                42,
                BingoManifestHasher.hash(480, 42, scoring, runtime, deck),
                scoring,
                runtime,
                deck,
                List.of(new TeamSnapshot(91, "red", "red", "#ff0000", List.of(player))),
                List.of(
                        new PlayerSnapshot(player, "player", ParticipantRole.PLAYER, 91),
                        new PlayerSnapshot(viewer, "viewer", ParticipantRole.SPECTATOR, null)));
    }

    @Test
    void onlyFrozenTeamsAndPlayersReceivePersonalCards() {
        var teams = Map.of(91, card("team"));
        var players = Map.of(player, card("personal"));
        var deck = new BingoDeck(base, teams, players, List.of());
        var source = manifest(deck, BingoRemix.DIFFERENTIAL);
        var codec = new BinaryProtocolCodec();
        var wire = codec.encodeManifest(source);
        assertEquals(source, codec.decodeManifest(wire));
        assertThrows(UnsupportedOperationException.class, () -> deck.players().get(player).clear());
        assertThrows(IllegalArgumentException.class, () -> manifest(deck, BingoRemix.NONE));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        manifest(
                                new BingoDeck(base, teams, Map.of(viewer, base), List.of()),
                                BingoRemix.DIFFERENTIAL));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        manifest(
                                new BingoDeck(base, Map.of(1, base), players, List.of()),
                                BingoRemix.DIFFERENTIAL));
        assertNotEquals(
                source.configHash(),
                manifest(
                                new BingoDeck(base, teams, Map.of(player, base), List.of()),
                                BingoRemix.DIFFERENTIAL)
                        .configHash());
        java.nio.ByteBuffer.wrap(wire).putInt(Integer.BYTES + 1, 10);
        assertThrows(IllegalArgumentException.class, () -> codec.decodeManifest(wire));
    }

    @Test
    void batchOrderIsPartOfTheDigestAndAllBatchesAreRequired() {
        assertEquals(0, RemixSchedule.variationCount(239));
        assertEquals(1, RemixSchedule.variationCount(240));
        assertEquals(1, RemixSchedule.variationCount(479));
        var a = card("a");
        var b = card("b");
        var first =
                manifest(
                        new BingoDeck(base, Map.of(), Map.of(), List.of(a, b)),
                        BingoRemix.VARIATION);
        var second =
                manifest(
                        new BingoDeck(base, Map.of(), Map.of(), List.of(b, a)),
                        BingoRemix.VARIATION);
        assertNotEquals(first.configHash(), second.configHash());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        manifest(
                                new BingoDeck(base, Map.of(), Map.of(), List.of(a)),
                                BingoRemix.VARIATION));
        assertThrows(
                IllegalArgumentException.class,
                () -> BingoDeck.shared(List.of(a.getFirst(), b.getFirst())));
    }

    @Test
    void largeRosterRoundTripsWithCanonicalCardOrder() {
        var ids = IntStream.range(0, 64).mapToObj(i -> new UUID(i, 1)).toList();
        var tasks =
                IntStream.range(0, 25)
                        .mapToObj(
                                i ->
                                        new BingoTaskSpec(
                                                i,
                                                "task-" + i,
                                                "item",
                                                Map.of("text", "x".repeat(512))))
                        .toList();
        var players = new LinkedHashMap<UUID, List<BingoTaskSpec>>();
        ids.reversed().forEach(id -> players.put(id, tasks.reversed()));
        var deck = new BingoDeck(tasks, Map.of(1, tasks), players, List.of());
        var scoring =
                new BingoScoringRules(
                        5, List.of(1), 0, 0, 0, rules(BingoRemix.DIFFERENTIAL).variant());
        var source =
                new MatchManifest(
                        ProtocolVersion.CURRENT,
                        UUID.randomUUID(),
                        1,
                        1,
                        "worker",
                        MatchRunMode.TEST,
                        480,
                        42,
                        BingoManifestHasher.hash(480, 42, scoring, runtime, deck),
                        scoring,
                        runtime,
                        deck,
                        List.of(new TeamSnapshot(1, "red", "red", "#ff0000", ids)),
                        ids.stream()
                                .map(
                                        id ->
                                                new PlayerSnapshot(
                                                        id, "player", ParticipantRole.PLAYER, 1))
                                .toList());
        var codec = new BinaryProtocolCodec();
        assertEquals(source, codec.decodeManifest(codec.encodeManifest(source)));
        assertEquals(ids, List.copyOf(deck.players().keySet()));
        assertEquals(tasks, deck.players().get(ids.getFirst()));
    }
}

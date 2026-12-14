package ink.ziip.championshipscore.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

class BinaryProtocolCodecTest {
    @Test
    void manifestRoundTripPreservesPresentationAndOptionalArrival() {
        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        List<String> mutableSection = new ArrayList<>(List.of("&#ff6b26第一段", "&f第二行"));
        BingoRuntimeRules runtimeRules =
                new BingoRuntimeRules(
                        new BingoStartRules(5, 3, 128, 17, 32, 180, List.of("night_vision:0")),
                        true,
                        45,
                        List.of(mutableSection),
                        BingoIntroductionMode.SPECTATOR,
                        new BingoLocationSnapshot(BingoDimension.OVERWORLD, 1.5, 80, -3.5, 90, 12),
                        new BingoLocationSnapshot(BingoDimension.NETHER, 4, 70, 8, 0, 0),
                        new BingoPresentation(Map.of("bingo.timer", "&#fff566剩余 %time%s")));
        List<BingoTaskSpec> tasks =
                List.of(
                        new BingoTaskSpec(
                                0,
                                "minecraft:stone",
                                "item",
                                Map.of("material", "minecraft:stone", "amount", "1")));
        BingoScoringRules scoring =
                new BingoScoringRules(
                        1,
                        List.of(40, 30),
                        50,
                        3,
                        10,
                        new BingoVariantRules(
                                BingoMode.SPEEDRUN,
                                BingoDifficulty.HARD,
                                3,
                                BingoRemix.GENESIS,
                                List.of("DIAMOND", "BLAZE_ROD")));
        String configHash =
                BingoManifestHasher.hash(900, 42L, scoring, runtimeRules, BingoDeck.shared(tasks));
        // Captured before the v11 runtime parameters were grouped into start rules.
        assertEquals(
                "7069bb47cee42a75f211714f49e5ac7aa6b52264243715ffee174c3e04c5ad5a", configHash);
        MatchManifest manifest =
                new MatchManifest(
                        ProtocolVersion.CURRENT,
                        UUID.fromString("10000000-0000-0000-0000-000000000001"),
                        3,
                        1_800_000_000_000L,
                        "bingo-1",
                        MatchRunMode.GAME,
                        900,
                        42L,
                        configHash,
                        scoring,
                        runtimeRules,
                        BingoDeck.shared(tasks),
                        List.of(
                                new TeamSnapshot(
                                        7, "red", "RED", "#ff0000", List.of(playerId), 1234.5D)),
                        List.of(
                                new PlayerSnapshot(
                                        playerId,
                                        "Player",
                                        ParticipantRole.PLAYER,
                                        7,
                                        false,
                                        321.5D)));

        mutableSection.add("不得进入快照");
        MatchManifest decoded =
                new BinaryProtocolCodec()
                        .decodeManifest(new BinaryProtocolCodec().encodeManifest(manifest));

        assertEquals(manifest, decoded);
        var codec = new BinaryProtocolCodec();
        byte[] encoded = codec.encodeManifest(manifest);
        assertEquals('2', encoded[3]);
        byte[] legacy = java.util.Arrays.copyOf(encoded, encoded.length - 1);
        legacy[3] = '1';
        legacy[8] = 11;
        var restored = codec.decodeManifest(legacy);
        assertEquals(11, restored.protocolVersion());
        assertEquals(manifest.runtimeRules(), restored.runtimeRules());
        assertEquals(manifest.configHash(), BingoManifestHasher.hash(restored));
        org.junit.jupiter.api.Assertions.assertArrayEquals(legacy, codec.encodeManifest(restored));
        byte[] future = java.util.Arrays.copyOf(encoded, encoded.length + 4);
        future[encoded.length - 1] = 4;
        future[encoded.length] = (byte) 0x80;
        future[encoded.length + 1] = 1;
        future[encoded.length + 2] = 1;
        future[encoded.length + 3] = 50;
        assertEquals(manifest, codec.decodeManifest(future));
        future[encoded.length + 2] = 2;
        assertThrows(IllegalArgumentException.class, () -> codec.decodeManifest(future));
        var table = new java.util.HashMap<String, String>();
        for (int i = 0; i < 120; i++) table.put("label." + i, "Message " + i);
        var bundle = PresentationBundle.of(table);
        var compact = manifest.withPresentation(bundle.bundleId(), Map.of());
        assertEquals(compact, codec.decodeManifest(codec.encodeManifest(compact)));
        org.junit.jupiter.api.Assertions.assertTrue(
                codec.encodeManifest(compact).length
                        < codec.encodeManifest(manifest.withPresentation(null, table)).length / 2);
        var payload = BinaryProtocolCodec.encodeMessages(table);
        assertEquals(bundle, BinaryProtocolCodec.decodeBundle(bundle.bundleId(), payload));
        payload[payload.length - 1] ^= 1;
        assertThrows(
                IllegalArgumentException.class,
                () -> BinaryProtocolCodec.decodeBundle(bundle.bundleId(), payload));
        assertEquals(
                List.of(List.of("&#ff6b26第一段", "&f第二行")),
                decoded.runtimeRules().introductionRules());
        assertEquals(decoded.configHash(), BingoManifestHasher.hash(decoded));
        assertThrows(
                UnsupportedOperationException.class,
                () -> decoded.runtimeRules().introductionRules().getFirst().add("不可修改"));
    }

    @Test
    void manifestHashIsIndependentOfTaskAttributeInsertionOrder() {
        Map<String, String> first = new java.util.LinkedHashMap<>();
        first.put("material", "minecraft:stone");
        first.put("amount", "2");
        Map<String, String> second = new java.util.LinkedHashMap<>();
        second.put("amount", "2");
        second.put("material", "minecraft:stone");
        BingoScoringRules scoring = new BingoScoringRules(1, List.of(40), 0, 0, 0);
        BingoRuntimeRules runtime =
                new BingoRuntimeRules(
                        new BingoStartRules(5, 5, 64, 0, 16, 0, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new BingoPresentation(java.util.Map.of()));

        assertEquals(
                BingoManifestHasher.hash(
                        300,
                        9L,
                        scoring,
                        runtime,
                        BingoDeck.shared(List.of(new BingoTaskSpec(0, "stone", "item", first)))),
                BingoManifestHasher.hash(
                        300,
                        9L,
                        scoring,
                        runtime,
                        BingoDeck.shared(List.of(new BingoTaskSpec(0, "stone", "item", second)))));
    }

    @Test
    void rejectsMalformedManifestBytes() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new BinaryProtocolCodec().decodeManifest(new byte[] {1, 2, 3}));
    }
}

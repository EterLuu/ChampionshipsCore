package ink.ziip.championshipscore.protocol.bingo;

import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Deterministic digest of every frozen input that can alter Worker-side Bingo execution. */
public final class BingoManifestHasher {
    private BingoManifestHasher() {}

    public static String hash(
            int durationSeconds,
            long cardSeed,
            BingoScoringRules scoring,
            BingoRuntimeRules runtimeRules,
            BingoDeck deck) {
        ProtocolSupport.required(scoring, "scoring");
        ProtocolSupport.required(runtimeRules, "runtimeRules");
        ProtocolSupport.required(deck, "deck");
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                DataOutputStream out = new DataOutputStream(bytes)) {
            // The frozen rules schema is unchanged by transport extensions.
            out.writeInt(ProtocolVersion.LEGACY);
            out.writeInt(durationSeconds);
            out.writeLong(cardSeed);
            BinaryProtocolCodec.writeBingoRules(out, scoring, runtimeRules, deck);
            out.flush();
            return HexFormat.of().formatHex(sha256(bytes.toByteArray()));
        } catch (IOException impossible) {
            throw new IllegalStateException("Unable to hash in-memory Bingo manifest", impossible);
        }
    }

    public static String hash(MatchManifest manifest) {
        ProtocolSupport.required(manifest, "manifest");
        return hash(
                manifest.durationSeconds(),
                manifest.cardSeed(),
                manifest.scoring(),
                manifest.runtimeRules(),
                manifest.deck());
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required", impossible);
        }
    }
}

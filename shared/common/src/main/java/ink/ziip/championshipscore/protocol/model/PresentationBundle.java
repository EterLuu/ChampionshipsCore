package ink.ziip.championshipscore.protocol.model;

import ink.ziip.championshipscore.protocol.codec.BinaryProtocolCodec;
import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;
import ink.ziip.championshipscore.shared.presentation.ThemePalette;

import java.security.*;
import java.util.*;

/** Content address covers sorted length-framed UTF-8 pairs, independent of map iteration order. */
public record PresentationBundle(String bundleId, Map<String, String> messages) {
    public PresentationBundle {
        messages = ProtocolSupport.immutableAttributes(messages);
        if (!digest(messages).equals(bundleId))
            throw new IllegalArgumentException("Invalid presentation digest");
    }

    public static PresentationBundle of(Map<String, String> messages) {
        return new PresentationBundle(digest(messages), messages);
    }

    private static String digest(Map<String, String> messages) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(BinaryProtocolCodec.encodeMessages(messages)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public ThemePalette theme() {
        return ThemePalette.from(messages);
    }
}

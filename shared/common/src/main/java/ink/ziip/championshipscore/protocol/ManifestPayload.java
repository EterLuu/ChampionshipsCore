package ink.ziip.championshipscore.protocol;

import java.util.Map;

/** MatchManifest validates the supported payloads across game packages on the plugin classpath. */
public interface ManifestPayload {
    GameType gameType();

    Map<String, String> messages();

    ManifestPayload withMessages(Map<String, String> messages);
}

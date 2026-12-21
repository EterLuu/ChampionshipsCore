package ink.ziip.championshipscore.protocol.minehunt;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.ManifestPayload;
import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;

import java.util.*;

/** Factions are immutable across disconnects. The enclosing manifest validates their teams. */
public record MineHuntManifestPayload(
        MineHuntSettings settings,
        Set<UUID> runners,
        Set<UUID> hunters,
        Map<String, String> messages)
        implements ManifestPayload {
    public MineHuntManifestPayload {
        Objects.requireNonNull(settings);
        runners = Set.copyOf(runners);
        hunters = Set.copyOf(hunters);
        if (runners.isEmpty() || !Collections.disjoint(runners, hunters))
            throw new IllegalArgumentException("Invalid MineHunt roster");
        messages = ProtocolSupport.immutableAttributes(messages);
    }

    /** Stage-one v13 derives hunter membership from the manifest's player list. */
    public MineHuntManifestPayload(
            int hunterFreezeSeconds, Set<UUID> runners, Map<String, String> messages) {
        this(MineHuntSettings.defaults(hunterFreezeSeconds), runners, Set.of(), messages);
    }

    public int hunterFreezeSeconds() {
        return settings.hunterFreezeSeconds();
    }

    @Override
    public GameType gameType() {
        return GameType.MINEHUNT;
    }

    @Override
    public MineHuntManifestPayload withMessages(Map<String, String> messages) {
        return new MineHuntManifestPayload(settings, runners, hunters, messages);
    }
}

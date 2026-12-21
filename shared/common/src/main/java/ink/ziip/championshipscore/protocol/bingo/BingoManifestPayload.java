package ink.ziip.championshipscore.protocol.bingo;

import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.protocol.ManifestPayload;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import java.util.Map;

public record BingoManifestPayload(
        long cardSeed, BingoScoringRules scoring, BingoRuntimeRules runtimeRules, BingoDeck deck)
        implements ManifestPayload {
    public BingoManifestPayload {
        ProtocolSupport.required(scoring, "scoring");
        ProtocolSupport.required(runtimeRules, "runtimeRules");
        ProtocolSupport.required(deck, "deck");
    }

    @Override
    public GameType gameType() {
        return GameType.BINGO;
    }

    @Override
    public Map<String, String> messages() {
        return runtimeRules.presentation().messages();
    }

    @Override
    public BingoManifestPayload withMessages(Map<String, String> messages) {
        var r = runtimeRules;
        var updated =
                new BingoRuntimeRules(
                        r.start(),
                        r.showIntroduction(),
                        r.introductionSeconds(),
                        r.introductionRules(),
                        r.introductionMode(),
                        r.introductionSpawn(),
                        r.spectatorSpawn(),
                        new WorldMatchPresentation(messages));
        return new BingoManifestPayload(cardSeed, scoring, updated, deck);
    }
}

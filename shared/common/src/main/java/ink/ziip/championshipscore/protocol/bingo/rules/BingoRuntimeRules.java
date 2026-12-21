package ink.ziip.championshipscore.protocol.bingo.rules;

import ink.ziip.championshipscore.protocol.bingo.BingoLocationSnapshot;
import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import java.util.List;

/** Core supplies the same start settings to local play and to this remote presentation. */
public record BingoRuntimeRules(
        BingoStartRules start,
        boolean showIntroduction,
        int introductionSeconds,
        List<List<String>> introductionRules,
        BingoIntroductionMode introductionMode,
        BingoLocationSnapshot introductionSpawn,
        BingoLocationSnapshot spectatorSpawn,
        WorldMatchPresentation presentation) {
    public BingoRuntimeRules {
        ProtocolSupport.required(start, "start");
        if (introductionSeconds < 1)
            throw new IllegalArgumentException("introductionSeconds must be positive");
        introductionRules =
                ProtocolSupport.immutableNestedList(introductionRules, "introductionRules");
        ProtocolSupport.required(introductionMode, "introductionMode");
        ProtocolSupport.required(presentation, "presentation");
    }
}

package ink.ziip.championshipscore.protocol.bingo.rules;

import ink.ziip.championshipscore.protocol.codec.ProtocolSupport;

import java.util.List;

/** Frozen preparation, placement and survival settings shared by both executors. */
public record BingoStartRules(
        int preparationSeconds,
        int finalCountdownSeconds,
        int scatterRadius,
        int scatterJitter,
        int scatterMaxTries,
        int pvpGraceSeconds,
        List<String> permanentEffects) {
    public BingoStartRules {
        if (preparationSeconds < 1)
            throw new IllegalArgumentException("preparationSeconds must be positive");
        if (finalCountdownSeconds < 0)
            throw new IllegalArgumentException("finalCountdownSeconds must not be negative");
        if (scatterRadius < 1) throw new IllegalArgumentException("scatterRadius must be positive");
        if (scatterJitter < 0)
            throw new IllegalArgumentException("scatterJitter must not be negative");
        if (scatterMaxTries < 1)
            throw new IllegalArgumentException("scatterMaxTries must be positive");
        if (pvpGraceSeconds < 0)
            throw new IllegalArgumentException("pvpGraceSeconds must not be negative");
        permanentEffects = ProtocolSupport.immutableList(permanentEffects, "permanentEffects");
        if (permanentEffects.stream().anyMatch(String::isBlank)) {
            throw new IllegalArgumentException("permanentEffects must not contain blank entries");
        }
    }
}

package ink.ziip.championshipscore.spi.game.bingo;

import ink.ziip.championshipscore.protocol.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import java.util.List;
import java.util.Objects;

/** SCC-side request before either the local instance or a remote worker owns the game. */
public record BingoStartRequest<T>(
        String area,
        boolean showIntroduction,
        GameRunMode runMode,
        List<T> teams,
        BingoVariantRules variant) {
    public BingoStartRequest(String area, boolean showIntroduction, GameRunMode runMode) {
        this(area, showIntroduction, runMode, List.of(), BingoVariantRules.FIXED_POINTS);
    }

    public BingoStartRequest(
            String area, boolean showIntroduction, GameRunMode runMode, List<T> teams) {
        this(area, showIntroduction, runMode, teams, BingoVariantRules.FIXED_POINTS);
    }

    public BingoStartRequest {
        Objects.requireNonNull(area, "area");
        Objects.requireNonNull(runMode, "runMode");
        Objects.requireNonNull(variant, "variant");
        teams = List.copyOf(Objects.requireNonNull(teams, "teams"));
        if (area.isBlank()) throw new IllegalArgumentException("area must not be blank");
        // The worker has no BaseGameInstance guard, so normalize the same lifecycle invariant at
        // the execution boundary before the value is frozen into a remote manifest.
        showIntroduction =
                runMode == GameRunMode.EVENT || runMode == GameRunMode.TEST_EVENT
                        ? showIntroduction
                        : false;
        if (runMode != GameRunMode.DAILY
                && runMode != GameRunMode.TEST
                && runMode != GameRunMode.TEST_EVENT) variant = BingoVariantRules.FIXED_POINTS;
    }
}

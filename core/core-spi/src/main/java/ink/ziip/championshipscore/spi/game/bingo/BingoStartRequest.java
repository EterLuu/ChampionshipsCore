package ink.ziip.championshipscore.spi.game.bingo;

import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.spi.game.GameRunMode;

import java.util.List;
import java.util.Objects;

/** Core admission request shared by local sessions and remote workers. */
public record BingoStartRequest<T>(
        String area,
        boolean showIntroduction,
        GameRunMode runMode,
        List<T> teams,
        BingoVariantRules variant)
        implements ink.ziip.championshipscore.spi.game.world.WorldStartRequest<T> {
    public ink.ziip.championshipscore.spi.game.GameTypeEnum game() {
        return ink.ziip.championshipscore.spi.game.GameTypeEnum.Bingo;
    }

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
        // Apply the same introduction policy before either execution mode freezes its roster.
        showIntroduction =
                runMode == GameRunMode.EVENT || runMode == GameRunMode.TEST_EVENT
                        ? showIntroduction
                        : false;
        if (runMode != GameRunMode.DAILY
                && runMode != GameRunMode.TEST
                && runMode != GameRunMode.TEST_EVENT) variant = BingoVariantRules.FIXED_POINTS;
    }
}

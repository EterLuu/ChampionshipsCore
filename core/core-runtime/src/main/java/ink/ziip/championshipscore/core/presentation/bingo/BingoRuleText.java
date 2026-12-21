package ink.ziip.championshipscore.core.presentation.bingo;

import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;

import java.util.List;
import java.util.Locale;

/** Renders the same rules for the local card, the frozen Worker card and the vote menu. */
public final class BingoRuleText {
    private BingoRuleText() {}

    public static String winHint(MessageService messages, BingoVariantRules rules) {
        if (rules.remix() == BingoRemix.COOP) return messages.tr("card.win_hint.coop");
        return switch (rules.mode()) {
            case POINTS -> messages.tr("card.win_hint.points");
            case QUANTITY -> messages.tr("card.win_hint.quantity");
            case DOMINATION -> messages.tr("card.win_hint.domination", rules.winLines());
            case SPEEDRUN -> messages.tr("card.win_hint.speedrun", rules.winLines());
        };
    }

    public static List<String> difficultyLore(MessageService messages, BingoDifficulty difficulty) {
        var weights = difficulty.tierWeights();
        return messages.lines(
                "card_difficulty." + difficulty.name().toLowerCase(Locale.ROOT) + ".lore",
                weights[0],
                weights[1],
                weights[2],
                weights[3],
                weights[4],
                difficulty.durationSeconds() / 60);
    }
}

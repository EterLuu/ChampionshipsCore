package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.RiptideRushMessages;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorInventory;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideColorFloorRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideDodgeRun;
import ink.ziip.championshipscore.games.riptiderush.mechanics.RiptideFloorColors;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;

import java.time.Duration;
import java.util.Locale;

/** Shared by the live course, interactive lesson and editor trial. */
public final class RiptidePresentation {
    public record Floor(Title title, Component actionbar, Component bossBar, float progress) {}

    static Component target(String template, RiptideColorFloorRun run) {
        var block = RiptideColorFloorInventory.block(run);
        return LegacyText.component(template.replace("%seconds%", seconds(run.remainingTicks())))
                .replaceText(builder -> builder.matchLiteral("%block%").replacement(block));
    }

    static Component indicator(RiptideColorFloorRun run) {
        return RiptideColorFloorInventory.indicator(run);
    }

    private RiptidePresentation() {}

    private static Component tint(Component text, TextColor color) {
        if (text.children().isEmpty()) return text.color(color);
        return text.color(color)
                .children(text.children().stream().map(child -> tint(child, color)).toList());
    }

    public static Floor floor(RiptideColorFloorRun run) {
        Component title =
                LegacyText.component(
                        run.preparing()
                                ? RiptideRushMessages.RIPTIDE_RUSH_FLOOR_INTRO_TITLE
                                : RiptideRushMessages.RIPTIDE_RUSH_FLOOR_TITLE.replace(
                                        "%seconds%", seconds(run.remainingTicks())));
        Component actionbar =
                target(
                        RiptideRushMessages.RIPTIDE_RUSH_FLOOR_ACTIONBAR
                                .replace("%round%", String.valueOf(run.roundNumber()))
                                .replace("%rounds%", String.valueOf(run.roundCount())),
                        run);
        return new Floor(
                Title.title(
                        tint(title, RiptideFloorColors.color(run.target())),
                        indicator(run),
                        Title.Times.times(
                                Duration.ZERO,
                                Duration.ofMillis(run.preparing() ? 1500 : 350),
                                Duration.ZERO)),
                actionbar,
                target(RiptideRushMessages.RIPTIDE_RUSH_FLOOR_BOSS_BAR, run),
                run.progress());
    }

    static Component floorActionbar(Component target, boolean shieldExpired, boolean shieldBreak) {
        if (!shieldExpired && !shieldBreak) return target;
        return LegacyText.component(
                        (shieldExpired
                                        ? RiptideRushMessages.RIPTIDE_RUSH_SPEED_SHIELD_BREAK
                                        : RiptideRushMessages.RIPTIDE_RUSH_SHIELD_BROKEN)
                                + MessageConfig.codeText(
                                        "games.RiptideRush.presentation.floor-separator"))
                .append(target);
    }

    static String dodgeTitle(RiptideDodgeRun run) {
        return RiptideRushMessages.RIPTIDE_RUSH_DODGE_TITLE.replace(
                "%direction%", run.direction().arrivalSide());
    }

    static String dodgeActionbar(int remainingTicks) {
        return RiptideRushMessages.RIPTIDE_RUSH_DODGE_ACTIONBAR.replace(
                "%seconds%", seconds(remainingTicks));
    }

    private static String seconds(int ticks) {
        return String.format(Locale.ROOT, "%.1f", ticks / 20D);
    }
}

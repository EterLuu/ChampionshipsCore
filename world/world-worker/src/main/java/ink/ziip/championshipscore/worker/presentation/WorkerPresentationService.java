package ink.ziip.championshipscore.worker.presentation;

import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.DurationText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;
import ink.ziip.championshipscore.shared.presentation.RuleIntroductionTimeline;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Manifest-driven rule presentation with the same 10-second first-section timing as Core. */
public final class WorkerPresentationService {
    private WorkerPresentationService() {}

    public static TextColor teamColor(TeamSnapshot team) {
        TextColor color = team == null ? null : TeamColors.parse(team.colorCode());
        return color == null ? NamedTextColor.WHITE : color;
    }

    public static int sectionAt(int elapsedSeconds, int durationSeconds, int sectionCount) {
        return RuleIntroductionTimeline.sectionAt(elapsedSeconds, durationSeconds, sectionCount);
    }

    public static void sendSection(
            Player player, List<String> lines, WorldMatchPresentation presentation) {
        var format = WorkerTheme.format(presentation);
        for (String line : lines) player.sendMessage(format.parse(line));
    }

    static Component component(String text) {
        return LegacyText.component(text);
    }

    public static Component timerTitle(
            WorldMatchPresentation presentation, boolean pvp, int remaining, int grace) {
        boolean hasPvp = presentation.messages().containsKey("bingo.timer-pvp");
        boolean hasProtection = presentation.messages().containsKey("bingo.timer-protection");
        if (hasPvp != hasProtection)
            throw new IllegalArgumentException("Both Bingo timer templates are required");
        String time = bossBarTime(presentation, remaining);
        String protection = bossBarTime(presentation, grace);
        if (hasPvp)
            return message(
                    presentation,
                    pvp ? "bingo.timer-pvp" : "bingo.timer-protection",
                    "%time%",
                    time,
                    "%grace%",
                    protection);
        // Older persisted manifests retain their exact composition and are never modified on read.
        return message(presentation, "bingo.timer", "%time%", time)
                .append(WorkerTheme.format(presentation).parse(legacyText("timer.separator")))
                .append(
                        pvp
                                ? message(presentation, "bingo.pvp-active")
                                : message(
                                        presentation,
                                        "bingo.pvp-protection",
                                        "%time%",
                                        protection));
    }

    // Historical manifests have no optional sidebar templates. Current matches freeze them in Core.
    static String legacyText(String key) {
        return switch (key) {
            case "timer.separator" -> "<muted> • ";
            case "sidebar.ranking-line" ->
                    "{rank.team-color}{rank.position}. {rank.team} <primary>{rank.score}";
            case "sidebar.ranking-none" -> "<muted>—";
            default -> throw new IllegalArgumentException("Unknown legacy display key: " + key);
        };
    }

    public static String bossBarTime(WorldMatchPresentation presentation, long seconds) {
        // Do not mutate old manifests: their persisted hash covers the original presentation map.
        if (!presentation.messages().containsKey("duration.seconds")
                && !presentation.messages().containsKey("duration.minutes-seconds"))
            return DurationText.legacyBossBarSeconds(seconds);
        return DurationText.bossBarSeconds(
                seconds,
                presentation.message("duration.seconds"),
                presentation.message("duration.minutes-seconds"));
    }

    public static Component message(
            WorldMatchPresentation presentation, String key, String... replacements) {
        var format = WorkerTheme.format(presentation);
        var values = new HashMap<String, Component>();
        var prefix = format.parse(presentation.messages().getOrDefault("prefix", ""));
        values.put("%prefix%", prefix);
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            String token = replacements[i];
            String value = replacements[i + 1];
            Component argument =
                    switch (token) {
                        case "%time%", "%grace%", "%game%", "%game_en%" -> format.parse(value);
                        case "%message%" ->
                                ComponentTemplates.render(
                                        LegacyText.legacyComponent(value),
                                        Map.of("%prefix%", prefix));
                        default -> Component.text(value);
                    };
            values.put(token, argument);
        }
        return ComponentTemplates.render(format.parse(presentation.message(key)), values);
    }

    /** Resolves one Core-owned Bingo sidebar line without invoking PlaceholderAPI on the worker. */
    static String sidebarLine(String template, String gameName, String status, int viewerTasks) {
        return sidebarLine(template, gameName, status, viewerTasks, "", "");
    }

    static String sidebarLine(
            String template,
            String gameName,
            String status,
            int viewerTasks,
            String roundLine,
            String viewerStatus) {
        return MessageTemplate.render(
                template,
                Map.of(
                        "{game.name}", gameName,
                        "{game.status}", status,
                        "{game.round-line}", roundLine,
                        "{viewer.status}", viewerStatus,
                        "{viewer.tasks}", Integer.toString(viewerTasks)));
    }

    /**
     * Bingo's time is already visible in the BossBar, so the sidebar mirrors Core-owned game
     * stages.
     */
    static String sidebarStatus(WorldMatchPresentation presentation, MatchState state) {
        return switch (state) {
            case PREPARING, READY, ROUTING -> status(presentation, "preparation");
            case COUNTDOWN -> status(presentation, "countdown");
            case RUNNING -> status(presentation, "progress");
            case SETTLING -> status(presentation, "stopping");
            case FINISHED, ABORTED -> status(presentation, "end");
            case SUSPENDED -> status(presentation, "loading");
            default -> status(presentation, "waiting");
        };
    }

    private static String status(WorldMatchPresentation presentation, String key) {
        return presentation.message("sidebar.status." + key);
    }
}

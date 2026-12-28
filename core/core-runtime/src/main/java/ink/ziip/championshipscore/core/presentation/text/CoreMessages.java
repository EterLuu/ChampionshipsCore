package ink.ziip.championshipscore.core.presentation.text;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.DailyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.hud.ActionBarCompositor;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.shared.presentation.DurationText;
import ink.ziip.championshipscore.shared.presentation.MessageTemplate;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Configured Core messages, player identity and server broadcasts. */
public final class CoreMessages {
    private CoreMessages() {}

    /** Applies a configured wrapper while preserving explicit styles in the original message. */
    public static Component styled(String key, String message) {
        return ComponentTemplates.render(
                MessageConfig.codeText(key), Map.of("%message%", LegacyText.component(message)));
    }

    public static String bossBarTime(long seconds) {
        return DurationText.bossBarSeconds(
                seconds,
                MessageConfig.codeText("presentation.duration.seconds"),
                MessageConfig.codeText("presentation.duration.minutes-seconds"));
    }

    public static String dailyMessage(String message) {
        // Existing DAILY templates may put the prefix token inside the selected message.
        // Keep that explicit compatibility expansion separate from wrapper interpolation.
        String prefixedMessage = message.replace("%prefix%", DailyMessages.DAILY_PREFIX);
        return MessageTemplate.render(
                DailyMessages.DAILY_PREFIXED,
                Map.of("%message%", prefixedMessage, "%prefix%", DailyMessages.DAILY_PREFIX));
    }

    /**
     * Neutral player name followed by the player's coloured team, matching the server chat
     * identity.
     */
    public static String formatPlayerName(RuntimePlugin plugin, @NotNull Player player) {
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        return formatPlayerName(player.getName(), team);
    }

    /** Offline-safe player identity for messages which only have a UUID. */
    public static String formatPlayerName(RuntimePlugin plugin, @NotNull UUID uuid) {

        return formatPlayerName(
                plugin.getPlayerManager().getPlayerName(uuid),
                plugin.getTeamManager().getTeamByPlayer(uuid));
    }

    /** Resolves a possibly offline player's team without creating or changing player data. */
    public static String formatPlayerName(RuntimePlugin plugin, @NotNull String name) {

        Player online = Bukkit.getPlayerExact(name);
        ChampionshipTeam team =
                online == null ? null : plugin.getTeamManager().getTeamByPlayer(online);
        if (team == null) {
            for (ChampionshipTeam candidate : plugin.getTeamManager().getTeamList()) {
                boolean member =
                        candidate.getMembers().stream()
                                .map(plugin.getPlayerManager()::getPlayerName)
                                .anyMatch(name::equalsIgnoreCase);
                if (member) {
                    team = candidate;
                    break;
                }
            }
        }
        return formatPlayerName(name, team);
    }

    /** Formats a known player/team pair without applying the team colour to the player's name. */
    public static String formatPlayerName(@NotNull String name, @Nullable ChampionshipTeam team) {
        return team == null
                ? formatPlayerNameOnly(name)
                : LegacyText.serialize(
                        ComponentTemplates.render(
                                MessageConfig.codeText("server.player-identity.with-team"),
                                Map.of(
                                        "%arg1%",
                                        Component.text(name),
                                        "%arg2%",
                                        LegacyText.legacyComponent(team.getColoredName()))));
    }

    /** Neutral player name for messages which already display the team separately. */
    public static String formatPlayerNameOnly(@NotNull String name) {
        return MessageTemplate.render(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("server.player-identity.name")),
                Map.of("%arg1%", name));
    }

    public static String getMessage(List<String> messages) {
        StringBuilder stringBuilder = new StringBuilder();

        for (String message : messages) {
            stringBuilder.append(LegacyText.translateColorCodes(message)).append('\n');
        }

        return stringBuilder.toString();
    }

    public static void playSoundToAllPlayers(Sound sound, float volume, float pitch) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    public static void sendMessageToAllPlayers(String message) {
        String translated = LegacyText.translateColorCodes(message);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.sendMessage(translated);
        }
    }

    public static void sendAdminSuccess(CommandSender sender, String message) {
        sender.sendMessage(formatAdminSuccess(message));
    }

    public static void sendAdminInfo(CommandSender sender, String message) {
        sender.sendMessage(formatAdminInfo(message));
    }

    public static void sendAdminError(CommandSender sender, String message) {
        sender.sendMessage(formatAdminError(message));
    }

    public static String formatAdminSuccess(String message) {
        return LegacyText.translateColorCodes(
                MessageConfig.codeText("admin.feedback.success", message));
    }

    public static String formatAdminInfo(String message) {
        return LegacyText.translateColorCodes(
                MessageConfig.codeText("admin.feedback.info", message));
    }

    public static String formatAdminError(String message) {
        return LegacyText.translateColorCodes(
                MessageConfig.codeText("admin.feedback.error", message));
    }

    private static final ActionBarCompositor BARS = new ActionBarCompositor();
    private static final SoundCueProfile SOUNDS = new SoundCueProfile();

    public static void clearFeedback(UUID id) {
        BARS.clear(id);
        SOUNDS.clear(id);
    }

    public static void clearFeedback() {
        BARS.clear();
        SOUNDS.clear();
    }

    public static void expireToasts() {
        BARS.expire(
                (id, component) -> {
                    Player player = Bukkit.getPlayer(id);
                    if (player != null) player.sendActionBar(component);
                });
    }

    public static Component pill(String key, Map<String, ?> values) {
        return ComponentTemplates.render(
                MessageConfig.codeText(key), ComponentTemplates.arguments(values));
    }

    public static void pushToast(Player player, String category, Component pill) {
        player.sendActionBar(BARS.pushToast(player.getUniqueId(), category, pill));
    }

    public static List<SoundCueProfile.Cue> scoreCues(UUID id, double amount, boolean team) {
        return SOUNDS.score(id, amount, team);
    }

    /** Call before awarding the kill points, whose own sound then stays silent. */
    public static void killCue(@org.jetbrains.annotations.Nullable Player killer) {
        if (killer != null) SOUNDS.kill(killer.getUniqueId()).forEach(cue -> cue.play(killer));
    }

    public static List<SoundCueProfile.Cue> spectatorScoreCues(UUID id) {
        return SOUNDS.spectatorScore(id);
    }

    public static void pushScoreToast(
            Player player,
            String category,
            double amount,
            java.util.function.DoubleFunction<Component> render) {
        player.sendActionBar(BARS.pushScoreToast(player.getUniqueId(), category, amount, render));
    }

    public static void sendActionBar(Player player, String message) {
        sendActionBar(player, LegacyText.component(message));
    }

    public static void spectatorStatus(Player player, Component status) {
        var frame = BARS.fallback(player.getUniqueId(), status);
        if (frame != null) player.sendActionBar(frame);
    }

    public static void sendObjectiveCue(Player player, Component cue) {
        player.sendActionBar(BARS.cue(player.getUniqueId(), cue));
    }

    public static void sendActionBar(Player player, Component status) {
        player.sendActionBar(BARS.ambient(player.getUniqueId(), status));
    }

    public static void sendActionBarToAllPlayers(String message) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            sendActionBar(player, message);
        }
    }

    public static void sendTitleToAllPlayers(String title, String subtitle) {
        sendTitleToAllPlayers(title, subtitle, 20);
    }

    public static void sendTitleToAllPlayers(String title, String subtitle, int stayTicks) {
        // Use the shared serializer so &#RRGGBB values retain their full six-digit colour
        // when the title is emitted outside a game instance (event round settlement, voting, etc.).
        Component titleComponent = LegacyText.component(title);
        Component subtitleComponent = LegacyText.component(subtitle);
        Title.Times times =
                Title.Times.times(Duration.ZERO, Duration.ofMillis(stayTicks * 50L), Duration.ZERO);
        Title titleMessage = Title.title(titleComponent, subtitleComponent, times);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.showTitle(titleMessage);
        }
    }
}

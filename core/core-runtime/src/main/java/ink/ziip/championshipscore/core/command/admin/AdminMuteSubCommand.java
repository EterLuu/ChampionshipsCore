package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.chat.MuteDuration;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.player.identity.PlayerUuidLookupException;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/** Administrator routes for persistent public-chat moderation. */
public final class AdminMuteSubCommand extends BaseSubCommand {
    public enum Action {
        MUTE,
        TEMPMUTE,
        UNMUTE
    }

    private final Action action;

    public AdminMuteSubCommand(RuntimePlugin plugin, Action action) {
        super(
                plugin,
                action.name().toLowerCase(java.util.Locale.ROOT),
                switch (action) {
                    case MUTE -> MessageConfig.codeText("admin-mute-sub-command.constructor-1");
                    case TEMPMUTE -> MessageConfig.codeText("admin-mute-sub-command.constructor-2");
                    case UNMUTE -> MessageConfig.codeText("admin-mute-sub-command.constructor-3");
                },
                switch (action) {
                    case MUTE -> MessageConfig.codeText("admin-mute-sub-command.constructor-4");
                    case TEMPMUTE -> MessageConfig.codeText("admin-mute-sub-command.constructor-5");
                    case UNMUTE -> MessageConfig.codeText("admin-mute-sub-command.constructor-6");
                },
                ADMIN_PERMISSION);
        this.action = action;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        int required = action == Action.TEMPMUTE ? 2 : 1;
        if (args.length < required || (action == Action.UNMUTE && args.length != 1)) {
            sendUsage(sender);
            return true;
        }
        String name = args[0];
        long duration = 0;
        if (action == Action.TEMPMUTE) {
            try {
                duration = MuteDuration.parseMillis(args[1]);
                Math.addExact(System.currentTimeMillis(), duration);
            } catch (IllegalArgumentException | ArithmeticException error) {
                CoreMessages.sendAdminError(sender, AdminMessages.ADMIN_MUTE_INVALID_DURATION);
                return true;
            }
        }
        String reason =
                args.length > required
                        ? String.join(" ", Arrays.copyOfRange(args, required, args.length))
                        : AdminMessages.MUTE_DEFAULT_REASON;
        final String moderationReason =
                reason == null || reason.isBlank() ? AdminMessages.MUTE_DEFAULT_REASON : reason;
        long requestedDuration = duration;
        CompletionStage<?> operation =
                action == Action.UNMUTE
                        ? plugin.getPublicChatMuteManager().unmute(name)
                        : plugin.getPublicChatMuteManager()
                                .mute(name, duration, moderationReason, sender.getName());
        operation.whenComplete(
                (result, failure) -> {
                    if (!plugin.isEnabled()) return;
                    plugin.getServer()
                            .getScheduler()
                            .runTask(
                                    plugin,
                                    () -> {
                                        if (failure != null) {
                                            Throwable cause = failure;
                                            while (cause instanceof CompletionException
                                                    && cause.getCause() != null)
                                                cause = cause.getCause();
                                            plugin.getLogger()
                                                    .log(
                                                            Level.WARNING,
                                                            "Public chat moderation failed for "
                                                                    + name,
                                                            cause);
                                            CoreMessages.sendAdminError(
                                                    sender,
                                                    (cause instanceof PlayerUuidLookupException
                                                                    ? AdminMessages
                                                                            .ADMIN_MUTE_LOOKUP_FAILED
                                                                    : AdminMessages
                                                                            .ADMIN_MUTE_SAVE_FAILED)
                                                            .replace("%player%", name));
                                            return;
                                        }
                                        String feedback =
                                                switch (action) {
                                                    case MUTE -> AdminMessages.ADMIN_MUTE_SET;
                                                    case TEMPMUTE ->
                                                            AdminMessages.ADMIN_TEMP_MUTE_SET;
                                                    case UNMUTE ->
                                                            Boolean.TRUE.equals(result)
                                                                    ? AdminMessages.ADMIN_UNMUTE_SET
                                                                    : AdminMessages
                                                                            .ADMIN_MUTE_NOT_MUTED;
                                                };
                                        CoreMessages.sendAdminSuccess(
                                                sender,
                                                feedback.replace("%player%", name)
                                                        .replace(
                                                                "%duration%",
                                                                MuteDuration.formatMillis(
                                                                        requestedDuration))
                                                        .replace("%reason%", moderationReason));
                                        if (action == Action.UNMUTE && !Boolean.TRUE.equals(result))
                                            return;
                                        Player target = Bukkit.getPlayerExact(name);
                                        if (target != null) {
                                            String notice =
                                                    switch (action) {
                                                        case MUTE ->
                                                                AdminMessages.CHAT_MUTED_PERMANENT;
                                                        case TEMPMUTE ->
                                                                AdminMessages.CHAT_MUTED_TEMPORARY;
                                                        case UNMUTE -> AdminMessages.CHAT_UNMUTED;
                                                    };
                                            target.sendMessage(
                                                    LegacyText.component(
                                                            notice.replace(
                                                                            "%reason%",
                                                                            moderationReason)
                                                                    .replace(
                                                                            "%remaining%",
                                                                            MuteDuration
                                                                                    .formatMillis(
                                                                                            requestedDuration))));
                                        }
                                    });
                });
        return true;
    }

    @Override
    public List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            var names =
                    new ArrayList<>(
                            Bukkit.getOnlinePlayers().stream().map(Player::getName).toList());
            if (action == Action.UNMUTE)
                names.addAll(plugin.getPublicChatMuteManager().mutedNames());
            return filterStartsWith(names.stream().distinct().sorted().toList(), args[0]);
        }
        if (args.length == 2 && action == Action.TEMPMUTE)
            return filterStartsWith(
                    List.of("30s", "5m", "30m", "1h", "1h30m", "1d", "7d"), args[1]);
        return List.of();
    }
}

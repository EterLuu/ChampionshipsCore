package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ServerMessages;

import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * The user-facing command index. Keep each canonical command and its help copy together here;
 * legacy routes deliberately do not appear in this catalogue.
 */
public final class CommandCatalog {
    private record Entry(String usage, String description) {}

    private static final List<Entry> PLAYER_COMMANDS =
            List.of(
                    new Entry("/cc spawn", MessageConfig.codeText("server.command.help.spawn")),
                    new Entry(
                            "/cc play [join <game>|leave|leaderboard]",
                            MessageConfig.codeText("server.command.help.play")),
                    new Entry(
                            "/cc party invite|accept|leave|disband|info",
                            MessageConfig.codeText("server.command.help.party")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.daily-usage"),
                            MessageConfig.codeText("server.command.help.daily")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.vote-usage"),
                            MessageConfig.codeText("server.command.help.vote")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.spectate-usage"),
                            MessageConfig.codeText("server.command.help.spectate")),
                    new Entry(
                            "/cc rank [teamboard|playerboard|info|recap]",
                            MessageConfig.codeText("server.command.help.rank")),
                    new Entry(
                            MessageConfig.codeText("server.command.rules.usage"),
                            MessageConfig.codeText("server.command.rules.description")));

    private static final List<Entry> ADMIN_COMMANDS =
            List.of(
                    new Entry(
                            "/cc switch [championship|daily]",
                            MessageConfig.codeText("server.command.help.switch")),
                    new Entry("/cc team", MessageConfig.codeText("server.command.help.teams")),
                    new Entry(
                            "/cc team add|delete|info|list|tphere ...",
                            MessageConfig.codeText("server.command.help.team-legacy")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.member-usage"),
                            MessageConfig.codeText("server.command.help.member")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.game-start-usage"),
                            MessageConfig.codeText("server.command.help.game-start")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.game-stop-usage"),
                            MessageConfig.codeText("server.command.help.game-stop")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.event-start-usage"),
                            MessageConfig.codeText("server.command.help.event-start")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.import-usage"),
                            MessageConfig.codeText("server.command.help.import")),
                    new Entry(
                            "/cc event sync",
                            MessageConfig.codeText("event.command.team-import.sync")),
                    new Entry(
                            MessageConfig.codeText("event.command.export.usage"),
                            MessageConfig.codeText("server.command.help.export")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.event-stop-usage"),
                            MessageConfig.codeText("server.command.help.event-stop")),
                    new Entry(
                            "/cc event reset|undo --confirm",
                            MessageConfig.codeText("server.command.help.reset")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.finale-usage"),
                            MessageConfig.codeText("server.command.help.finale")),
                    new Entry(
                            "/cc finale dodgebolt"
                                    + " pause|resume|restart-round|eliminate|force-win|stop ...",
                            MessageConfig.codeText("server.command.help.referee")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.edit-usage"),
                            MessageConfig.codeText("server.command.help.edit")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.blueprint-usage"),
                            MessageConfig.codeText("server.command.help.blueprint")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.audit-usage"),
                            MessageConfig.codeText("server.command.help.audit")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.preview-usage"),
                            MessageConfig.codeText("server.command.help.preview")),
                    new Entry(
                            MessageConfig.codeText("admin.command.map-install.usage"),
                            MessageConfig.codeText("admin.command.map-install.description")),
                    new Entry(
                            "/cc admin vote|world ...",
                            MessageConfig.codeText("server.command.help.vote-and-world")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.mute-usage"),
                            MessageConfig.codeText("server.command.help.mute")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.tempmute-usage"),
                            MessageConfig.codeText("server.command.help.tempmute")),
                    new Entry(
                            MessageConfig.codeText("server.command.help.unmute-usage"),
                            MessageConfig.codeText("server.command.help.unmute")),
                    new Entry(
                            "/cc admin reload|sudo|teleport|set-max-player ...",
                            MessageConfig.codeText("server.command.help.maintenance")));

    private CommandCatalog() {}

    public static void send(@NotNull CommandSender sender) {
        boolean admin = sender.hasPermission(MainCommand.ADMIN_PERMISSION);
        boolean player = admin || sender.hasPermission(MainCommand.PLAYER_PERMISSION);
        if (!player && !admin) {
            sender.sendMessage(ServerMessages.NO_PERMISSION);
            return;
        }

        StringBuilder message = new StringBuilder(AdminMessages.COMMAND_CATALOG_HEADER);
        if (player) appendSection(message, AdminMessages.COMMAND_CATALOG_PLAYER, PLAYER_COMMANDS);
        if (admin) appendSection(message, AdminMessages.COMMAND_CATALOG_ADMIN, ADMIN_COMMANDS);
        sender.sendMessage(message.toString());
    }

    private static void appendSection(
            @NotNull StringBuilder message, @NotNull String title, @NotNull List<Entry> entries) {
        message.append("\n").append(title);
        for (Entry entry : entries) {
            message.append("\n")
                    .append(
                            AdminMessages.COMMAND_CATALOG_ROW
                                    .replace("%usage%", entry.usage())
                                    .replace("%description%", entry.description()));
        }
    }
}

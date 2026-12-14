package ink.ziip.championshipscore.command.event;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.event.ChampionshipResultsExporter;
import ink.ziip.championshipscore.api.event.EventStateStore;
import ink.ziip.championshipscore.api.rank.ChampionshipArchiveSnapshot;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

public final class EventExportSubCommand extends BaseSubCommand {
    public EventExportSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "export",
                MessageConfig.codeText("event-export-sub-command.constructor-1"),
                MessageConfig.codeText("event-export-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        String champion = args.length == 0 ? null : String.join(" ", args);
        EventStateStore.ActiveEvent active = new EventStateStore(plugin).load();
        if (active == null) {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_EXPORT_NO_EVENT);
            return true;
        }
        if (plugin.getScheduleManager().hasRunningFormalEvent()) {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_EXPORT_STILL_RUNNING);
            return true;
        }
        if (plugin.getRankManager().getRound() < 1) {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_EXPORT_NO_POINTS);
            return true;
        }
        CoreMessages.sendAdminInfo(sender, EventMessages.EVENT_EXPORT_SUMMARIZING);
        plugin.getRankManager()
                .createChampionshipArchiveSnapshot()
                .whenComplete(
                        (snapshot, failure) -> {
                            if (failure != null) {
                                error(sender, failure.getMessage());
                                return;
                            }
                            Bukkit.getScheduler()
                                    .runTaskAsynchronously(
                                            plugin,
                                            () -> write(sender, active, snapshot, champion));
                        });
        return true;
    }

    private void write(
            CommandSender sender,
            EventStateStore.ActiveEvent active,
            ChampionshipArchiveSnapshot snapshot,
            String champion) {
        try {
            Path exported =
                    ChampionshipResultsExporter.export(
                            plugin.getDataFolder().toPath(), active, snapshot, champion);
            if (Boolean.TRUE.equals(
                    ink.ziip.championshipscore.configuration.config.CCConfig
                            .WEB_LEADERBOARD_SYNC_ENABLED)) {
                try (var client = EventCommandSupport.webClient()) {
                    client.submitResults(exported);
                } catch (Exception uploadFailure) {
                    plugin.getLogger()
                            .log(
                                    java.util.logging.Level.WARNING,
                                    "Local event results export succeeded but cc-web upload failed",
                                    uploadFailure);
                }
            }
            Bukkit.getScheduler()
                    .runTask(
                            plugin,
                            () ->
                                    CoreMessages.sendAdminSuccess(
                                            sender,
                                            EventMessages.EVENT_EXPORT_COMPLETED
                                                    .replace("%event%", active.title())
                                                    .replace(
                                                            "%teams%",
                                                            String.valueOf(snapshot.teams().size()))
                                                    .replace(
                                                            "%players%",
                                                            String.valueOf(
                                                                    snapshot.players().size()))
                                                    .replace("%file%", String.valueOf(exported))));
        } catch (Exception failure) {
            plugin.getLogger()
                    .log(java.util.logging.Level.WARNING, "Unable to export event scores", failure);
            error(sender, failure.getMessage());
        }
    }

    private void error(CommandSender sender, String message) {
        String detail =
                message == null || message.isBlank() ? EventMessages.EVENT_UNKNOWN_ERROR : message;
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () ->
                                CoreMessages.sendAdminError(
                                        sender,
                                        EventMessages.EVENT_EXPORT_FAILED.replace(
                                                "%detail%", detail)));
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        return plugin.getTeamManager().getTeamList().stream()
                .map(team -> team.getName())
                .filter(
                        name ->
                                name.toLowerCase(java.util.Locale.ROOT)
                                        .startsWith(
                                                String.join(" ", args)
                                                        .toLowerCase(java.util.Locale.ROOT)))
                .toList();
    }
}

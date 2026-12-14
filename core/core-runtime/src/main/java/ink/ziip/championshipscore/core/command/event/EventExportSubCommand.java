package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.ChampionshipResultsExporter;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.ChampionshipArchiveSnapshot;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

public final class EventExportSubCommand extends BaseSubCommand {
    public EventExportSubCommand(RuntimePlugin plugin) {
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
        var store = EventStateStore.forPlugin(plugin);
        EventStateStore.ActiveEvent active = store.load();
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
        // Serialize exports with roster changes and other writes to the same slug's JSON file.
        plugin.getScheduleManager()
                .changeIdleEvent(
                        () ->
                                plugin.getRankManager()
                                        .createChampionshipArchiveSnapshot()
                                        .thenApplyAsync(
                                                snapshot ->
                                                        write(store, active, snapshot, champion),
                                                task ->
                                                        Bukkit.getScheduler()
                                                                .runTaskAsynchronously(
                                                                        plugin, task)))
                .whenComplete(
                        (result, failure) -> {
                            if (!plugin.isLoaded()) return;
                            if (failure != null) {
                                plugin.getLogger()
                                        .log(
                                                Level.WARNING,
                                                "Unable to export event scores",
                                                failure);
                                CoreMessages.sendAdminError(
                                        sender,
                                        EventMessages.EVENT_EXPORT_FAILED.replace(
                                                "%detail%", detail(failure)));
                            } else if (result.warning())
                                CoreMessages.sendAdminError(sender, result.message());
                            else CoreMessages.sendAdminSuccess(sender, result.message());
                        });
        return true;
    }

    record ExportResult(boolean warning, String message) {}

    ExportResult write(
            EventStateStore store,
            EventStateStore.ActiveEvent active,
            ChampionshipArchiveSnapshot snapshot,
            String champion) {
        Path exported;
        try {
            exported =
                    ChampionshipResultsExporter.export(
                            plugin.getDataFolder().toPath(), active, snapshot, champion);
        } catch (java.io.IOException failure) {
            throw new CompletionException(failure);
        }
        String saved =
                EventMessages.EVENT_EXPORT_COMPLETED
                        .replace("%event%", active.title())
                        .replace("%teams%", String.valueOf(snapshot.teams().size()))
                        .replace("%players%", String.valueOf(snapshot.players().size()))
                        .replace("%file%", exported.toString());
        if (champion == null)
            return new ExportResult(
                    false, saved + MessageConfig.codeText("event-export-sub-command.preview"));
        try (var client = EventCommandSupport.webClient()) {
            if (!client.hasCredentials())
                return new ExportResult(
                        false,
                        saved + MessageConfig.codeText("event-export-sub-command.no-credentials"));
            client.submitResults(exported);
        } catch (Exception failure) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Local event results export succeeded but cc-web upload failed",
                            failure);
            return new ExportResult(
                    true,
                    MessageConfig.codeText("event-export-sub-command.upload-failed")
                            .replace("%file%", exported.toString())
                            .replace("%champion%", champion)
                            .replace("%detail%", detail(failure)));
        }
        if (!store.markArchived(active.id()))
            return new ExportResult(
                    true,
                    saved + MessageConfig.codeText("event-export-sub-command.archive-failed"));
        return new ExportResult(
                false, saved + MessageConfig.codeText("event-export-sub-command.uploaded"));
    }

    private static String detail(Throwable failure) {
        if (failure instanceof CompletionException && failure.getCause() != null)
            failure = failure.getCause();
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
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

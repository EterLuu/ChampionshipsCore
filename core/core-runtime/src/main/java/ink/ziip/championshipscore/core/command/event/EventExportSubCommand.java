package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.ChampionshipResultsExporter;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.WebEventApiClient;
import ink.ziip.championshipscore.core.finale.FinaleResolution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.rank.ChampionshipArchiveSnapshot;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

public final class EventExportSubCommand extends BaseSubCommand {
    public EventExportSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "export",
                MessageConfig.codeText("event.command.export.description"),
                MessageConfig.codeText("event.command.export.usage"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        ExportOptions options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException invalid) {
            CoreMessages.sendAdminError(
                    sender, MessageConfig.codeText("event.command.export.usage"));
            return true;
        }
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
                                                        write(
                                                                store,
                                                                active,
                                                                snapshot,
                                                                options.champion(),
                                                                options.resolution()),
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
        return write(store, active, snapshot, champion, null);
    }

    private ExportResult write(
            EventStateStore store,
            EventStateStore.ActiveEvent active,
            ChampionshipArchiveSnapshot snapshot,
            String champion,
            FinaleResolution resolution) {
        if (resolution != null)
            plugin.getLogger()
                    .warning(
                            "Overriding finale resolution for "
                                    + active.id()
                                    + " champion "
                                    + champion
                                    + " with "
                                    + resolution);
        else if (champion != null
                && active.finale() != null
                && !champion.equalsIgnoreCase(active.finale().championTeam()))
            plugin.getLogger()
                    .warning(
                            "Exported champion "
                                    + champion
                                    + " differs from recorded winner "
                                    + active.finale().championTeam()
                                    + ". Omitting finaleResolution.");
        Path exported;
        try {
            exported =
                    ChampionshipResultsExporter.export(
                            plugin.paths().root(), active, snapshot, champion, resolution);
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
                    false, saved + MessageConfig.codeText("event.command.export.preview"));
        try (var client = EventCommandSupport.webClient()) {
            if (!client.hasCredentials())
                return new ExportResult(
                        false,
                        saved + MessageConfig.codeText("event.command.export.no-credentials"));
            client.submitResults(exported);
        } catch (WebEventApiClient.ResultsAlreadyPublished conflict) {
            return new ExportResult(
                    true, saved + MessageConfig.codeText("event.command.export.already-published"));
        } catch (Exception failure) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            "Local event results export succeeded but cc-web upload failed",
                            failure);
            return new ExportResult(
                    true,
                    MessageConfig.codeText("event.command.export.upload-failed")
                            .replace("%file%", exported.toString())
                            .replace(
                                    "%champion%",
                                    new ExportOptions(champion, resolution).arguments())
                            .replace("%detail%", detail(failure)));
        }
        if (!store.markArchived(active.id()))
            return new ExportResult(
                    true, saved + MessageConfig.codeText("event.command.export.archive-failed"));
        return new ExportResult(
                false, saved + MessageConfig.codeText("event.command.export.uploaded"));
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
        if (args.length >= 2 && args[args.length - 2].equals("--resolution"))
            return complete(List.of("played", "force-win"), args[args.length - 1]);
        if (args.length > 0 && args[args.length - 1].startsWith("--"))
            return complete(List.of("--resolution"), args[args.length - 1]);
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

    record ExportOptions(String champion, FinaleResolution resolution) {
        String arguments() {
            if (resolution == null) return champion;
            return champion
                    + " --resolution "
                    + (resolution == FinaleResolution.PLAYED ? "played" : "force-win");
        }
    }

    static ExportOptions parse(String... args) {
        var name = new ArrayList<String>();
        FinaleResolution resolution = null;
        for (int i = 0; i < args.length; i++) {
            if (!args[i].equals("--resolution")) {
                name.add(args[i]);
                continue;
            }
            if (resolution != null || ++i == args.length) throw new IllegalArgumentException();
            resolution =
                    switch (args[i]) {
                        case "played" -> FinaleResolution.PLAYED;
                        case "force-win" -> FinaleResolution.FORCE_WIN;
                        default -> throw new IllegalArgumentException();
                    };
        }
        if (name.isEmpty() && resolution != null) throw new IllegalArgumentException();
        return new ExportOptions(name.isEmpty() ? null : String.join(" ", name), resolution);
    }
}

package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.EventTeamImport;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.core.vote.VotePoolStore;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

public final class EventTeamImportSubCommand extends BaseSubCommand {
    private final boolean liveSync;

    public EventTeamImportSubCommand(RuntimePlugin plugin) {
        this(plugin, false);
    }

    EventTeamImportSubCommand(RuntimePlugin plugin, boolean liveSync) {
        super(
                plugin,
                liveSync ? "sync" : "import",
                liveSync
                        ? MessageConfig.codeText("event.command.team-import.sync")
                        : MessageConfig.codeText("event.command.team-import.description"),
                liveSync
                        ? "/cc event sync"
                        : MessageConfig.codeText("event.command.team-import.usage"));
        this.liveSync = liveSync;
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (liveSync
                ? args.length != 0
                : args.length != 2 || !args[1].equalsIgnoreCase("--confirm")) {
            sendUsage(sender);
            return true;
        }
        var store = EventStateStore.forPlugin(plugin);
        var active = store.load();
        if (liveSync && (active == null || active.archived())) {
            CoreMessages.sendAdminError(
                    sender,
                    active == null
                            ? EventMessages.EVENT_START_NO_EVENT
                            : EventMessages.EVENT_START_ARCHIVED);
            return true;
        }
        CoreMessages.sendAdminInfo(
                sender,
                liveSync
                        ? MessageConfig.codeText("event.command.team-import.syncing")
                        : EventMessages.EVENT_IMPORT_VALIDATING);
        String source = liveSync ? active.id() : args[0];
        plugin.getScheduleManager()
                .changeIdleEvent(() -> importEvent(store, source))
                .whenComplete(
                        (message, failure) -> {
                            if (!plugin.isLoaded()) return;
                            if (failure == null) {
                                CoreMessages.sendAdminSuccess(sender, message);
                                return;
                            }
                            Throwable error =
                                    failure instanceof CompletionException
                                                    && failure.getCause() != null
                                            ? failure.getCause()
                                            : failure;
                            plugin.getLogger()
                                    .log(
                                            java.util.logging.Level.WARNING,
                                            "Unable to import cc-web event teams",
                                            error);
                            String detail = error.getMessage();
                            CoreMessages.sendAdminError(
                                    sender,
                                    EventMessages.EVENT_IMPORT_FAILED.replace(
                                            "%detail%",
                                            detail == null || detail.isBlank()
                                                    ? EventMessages.EVENT_UNKNOWN_ERROR
                                                    : detail));
                        });
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!liveSync && args.length == 2) return complete(List.of("--confirm"), args[1]);
        return Collections.emptyList();
    }

    private CompletionStage<String> importEvent(EventStateStore store, String source) {
        Executor background = action -> Bukkit.getScheduler().runTaskAsynchronously(plugin, action);
        Executor main = action -> Bukkit.getScheduler().runTask(plugin, action);
        return CompletableFuture.supplyAsync(
                        () -> {
                            try (var client = EventCommandSupport.webClient()) {
                                if (!client.hasCredentials())
                                    throw new IllegalStateException(
                                            MessageConfig.codeText(
                                                    "event.command.team-import.credentials"));
                                var imported =
                                        liveSync
                                                ? client.fetchEventRoster(source)
                                                : client.fetchTeamImport(source);
                                List<TeamImportEntry> teams =
                                        EventCommandSupport.validateImport(imported);
                                boolean reset =
                                        !liveSync
                                                && EventCommandSupport.resetsScores(
                                                        store.load(), imported.event());
                                return new ImportPlan(imported, teams, reset);
                            } catch (Exception failure) {
                                throw new CompletionException(failure);
                            }
                        },
                        background)
                .thenComposeAsync(
                        plan -> {
                            if (!plugin.isLoaded() || plugin.getEventStateStore() != store)
                                return CompletableFuture.failedFuture(new CancellationException());
                            var current = store.load();
                            if (liveSync
                                    && (current == null
                                            || current.archived()
                                            || !current.id().equalsIgnoreCase(source)))
                                return CompletableFuture.failedFuture(
                                        new IllegalStateException(EventMessages.EVENT_CHANGE_BUSY));
                            var event = plan.imported().event();
                            return plugin.getTeamManager()
                                    .replaceFormalTeams(plan.teams(), plan.resetScores())
                                    .thenComposeAsync(
                                            replaced -> {
                                                if (!Boolean.TRUE.equals(replaced))
                                                    throw new IllegalStateException(
                                                            EventMessages
                                                                    .EVENT_IMPORT_DATABASE_FAILED);
                                                try {
                                                    if (!plugin.isLoaded()
                                                            || plugin.getEventStateStore() != store)
                                                        throw new CancellationException();
                                                    store.save(event);
                                                    VotePoolStore.forPlugin(plugin)
                                                            .saveRestricted(
                                                                    EventCommandSupport
                                                                            .scoringPoolGames(
                                                                                    event));
                                                    plugin.getRankManager()
                                                            .reloadActiveEventScoring();
                                                } catch (Exception stateFailure) {
                                                    throw new IllegalStateException(
                                                            EventMessages
                                                                    .EVENT_IMPORT_STATE_SAVE_FAILED,
                                                            stateFailure);
                                                }
                                                return plugin.getRankManager()
                                                        .refreshFromDatabase();
                                            },
                                            background)
                                    .thenApplyAsync(
                                            ignored -> {
                                                if (!plugin.isLoaded()
                                                        || plugin.getEventStateStore() != store)
                                                    throw new CancellationException();
                                                if (plugin.getVoteManager() != null)
                                                    plugin.getVoteManager().ballotInputsChanged();
                                                var coverage =
                                                        plugin.getTeamManager()
                                                                .importCoverage(plan.teams());
                                                String detail =
                                                        EventCommandSupport.importCoverage(
                                                                coverage);
                                                if (!coverage.complete())
                                                    throw new IllegalStateException(detail);
                                                return EventCommandSupport.importCompleted(
                                                                event.title(),
                                                                plan.teams(),
                                                                plan.resetScores())
                                                        + detail
                                                        + EventCommandSupport.poolSummary(event);
                                            },
                                            main);
                        },
                        main);
    }

    private record ImportPlan(
            EventTeamImport imported, List<TeamImportEntry> teams, boolean resetScores) {}
}

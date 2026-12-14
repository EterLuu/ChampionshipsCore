package ink.ziip.championshipscore.command.event;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.event.EventStateStore;
import ink.ziip.championshipscore.api.event.EventTeamImport;
import ink.ziip.championshipscore.api.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.command.BaseSubCommand;
import ink.ziip.championshipscore.configuration.config.message.EventMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

public final class EventTeamImportSubCommand extends BaseSubCommand {
    public EventTeamImportSubCommand(CorePlugin plugin) {
        super(
                plugin,
                "import",
                MessageConfig.codeText("event-team-import-sub-command.constructor-1"),
                MessageConfig.codeText("event-team-import-sub-command.constructor-2"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length != 2 || !args[1].equalsIgnoreCase("--confirm")) {
            sendUsage(sender);
            return true;
        }
        CoreMessages.sendAdminInfo(sender, EventMessages.EVENT_IMPORT_VALIDATING);
        String eventId = args[0];
        plugin.getScheduleManager()
                .changeIdleEvent(() -> importEvent(eventId))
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
        if (args.length == 2) return complete(List.of("--confirm"), args[1]);
        return Collections.emptyList();
    }

    private CompletionStage<String> importEvent(String eventId) {
        Executor background = action -> Bukkit.getScheduler().runTaskAsynchronously(plugin, action);
        Executor main = action -> Bukkit.getScheduler().runTask(plugin, action);
        return CompletableFuture.supplyAsync(
                        () -> {
                            try (var client = EventCommandSupport.webClient()) {
                                var imported = client.fetchTeamImport(eventId);
                                List<TeamImportEntry> teams =
                                        EventCommandSupport.validateImport(imported);
                                boolean reset =
                                        EventCommandSupport.resetsScores(
                                                new EventStateStore(plugin).load(),
                                                imported.event());
                                return new ImportPlan(imported, teams, reset);
                            } catch (Exception failure) {
                                throw new CompletionException(failure);
                            }
                        },
                        background)
                .thenComposeAsync(
                        plan -> {
                            if (!plugin.isLoaded())
                                return CompletableFuture.failedFuture(new CancellationException());
                            return plugin.getTeamManager()
                                    .replaceFormalTeams(plan.teams(), plan.resetScores())
                                    .thenApplyAsync(
                                            replaced -> {
                                                if (!Boolean.TRUE.equals(replaced))
                                                    throw new IllegalStateException(
                                                            EventMessages
                                                                    .EVENT_IMPORT_DATABASE_FAILED);
                                                try {
                                                    new EventStateStore(plugin)
                                                            .save(plan.imported().event());
                                                    plugin.getRankManager()
                                                            .reloadActiveEventScoring();
                                                } catch (Exception stateFailure) {
                                                    throw new IllegalStateException(
                                                            EventMessages
                                                                    .EVENT_IMPORT_STATE_SAVE_FAILED,
                                                            stateFailure);
                                                }
                                                return EventCommandSupport.importCompleted(
                                                        plan.imported().event().title(),
                                                        plan.teams(),
                                                        plan.resetScores());
                                            },
                                            background);
                        },
                        main);
    }

    private record ImportPlan(
            EventTeamImport imported, List<TeamImportEntry> teams, boolean resetScores) {}
}

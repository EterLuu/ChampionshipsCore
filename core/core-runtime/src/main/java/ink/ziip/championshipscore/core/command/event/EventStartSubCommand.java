package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.schedule.ScheduleManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class EventStartSubCommand extends BaseSubCommand {
    public EventStartSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "start",
                MessageConfig.codeText("event.command.start.description"),
                MessageConfig.codeText("event.command.start.usage"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 1) {
            sendUsage(sender);
            return true;
        }
        GameTypeEnum game = EventCommandSupport.parse(args[0]);
        if (game == null
                || !plugin.getGameManager().isGameEnabled(game)
                || !EventCommandSupport.canSchedule(plugin, game)) {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_START_GAME_INVALID);
            return true;
        }
        EventStateStore.ActiveEvent active = EventStateStore.forPlugin(plugin).load();
        // The cc-web import is auxiliary: its game pool never gates a start. Only an event that was
        // explicitly closed (archived) stops further formal rounds.
        if (active != null && active.archived()) {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_START_ARCHIVED);
            return true;
        }
        String outsidePool =
                active == null || active.allows(game)
                        ? null
                        : EventMessages.EVENT_START_GAME_OUTSIDE_POOL
                                .replace("%event%", active.title())
                                .replace("%game%", game.name());

        ScheduleManager.EventAction action;
        try {
            var arguments =
                    ink.ziip.championshipscore.core.game.start.GameStartArguments.parse(args, true);
            if (FinaleGameRegistry.isRegistered(game)) {
                arguments.arenas().resolve(1);
                ink.ziip.championshipscore.api.team.ChampionshipTeam right = null, left = null;
                if (!arguments.allTeams()) {
                    var teams =
                            new ink.ziip.championshipscore.core.game.start.GameStartService(plugin)
                                    .resolveTeamSelection(arguments);
                    right = teams.get(0);
                    left = teams.get(1);
                }
                plugin.getScheduleManager()
                        .requestFinale(game, arguments.map(), right, left, sender, false);
                if (outsidePool != null) CoreMessages.sendAdminInfo(sender, outsidePool);
                return true;
            }
            action =
                    plugin.getScheduleManager()
                            .startOrStopFormalEvent(arguments, sender::sendMessage);
        } catch (IllegalArgumentException failure) {
            CoreMessages.sendAdminError(sender, failure.getMessage());
            return true;
        }
        if (action == ScheduleManager.EventAction.STARTED) {
            CoreMessages.sendAdminSuccess(
                    sender, EventMessages.EVENT_START_STARTED.replace("%game%", game.name()));
            if (outsidePool != null) CoreMessages.sendAdminInfo(sender, outsidePool);
        } else if (action == ScheduleManager.EventAction.STOPPED) {
            CoreMessages.sendAdminInfo(
                    sender,
                    EventMessages.EVENT_START_EMERGENCY_STOPPED.replace("%game%", game.name()));
        } else if (action == ScheduleManager.EventAction.UNAVAILABLE) {
            String reason = plugin.getScheduleManager().getFormalEventStartFailure(game);
            CoreMessages.sendAdminError(
                    sender,
                    EventMessages.EVENT_START_UNAVAILABLE
                            .replace("%game%", game.toString())
                            .replace(
                                    "%detail%",
                                    reason == null
                                            ? MessageConfig.codeText(
                                                    "event.command.start.requirements-unmet")
                                            : reason));
        } else {
            CoreMessages.sendAdminError(sender, EventMessages.EVENT_START_NO_SCHEDULE);
        }
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(EventCommandSupport.enabledFormalGames(plugin), args[0]);
        return new ink.ziip.championshipscore.core.command.game.start.GameStartMainCommand(plugin)
                .completeArguments(args, true);
    }
}

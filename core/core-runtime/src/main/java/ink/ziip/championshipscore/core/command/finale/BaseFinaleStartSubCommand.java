package ink.ziip.championshipscore.core.command.finale;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.finale.FinaleGameDefinition;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Shared map, team and roster-override completion for both ways of starting a finale. */
abstract class BaseFinaleStartSubCommand extends BaseSubCommand {
    protected final FinaleGameDefinition definition;

    BaseFinaleStartSubCommand(
            RuntimePlugin plugin,
            FinaleGameDefinition definition,
            String name,
            String description,
            String usage) {
        super(plugin, name, description, usage);
        this.definition = definition;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1) {
            var manager = plugin.getGameManager().getAreaManager(definition.gameType());
            return manager == null
                    ? Collections.emptyList()
                    : filterStartsWith(manager.getAreaNameList(), args[0]);
        }
        if (args.length == 2)
            return filterStartsWith(plugin.getTeamManager().getTeamNameList(), args[1]);
        if (args.length == 3) {
            List<String> teams = new ArrayList<>(plugin.getTeamManager().getTeamNameList());
            teams.removeIf(name -> name.equalsIgnoreCase(args[1]));
            return filterStartsWith(teams, args[2]);
        }
        if (args.length == 4 && definition.supportsPartialRoster())
            return filterStartsWith(List.of("--force"), args[3]);
        return Collections.emptyList();
    }
}

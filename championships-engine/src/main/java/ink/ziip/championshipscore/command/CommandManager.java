package ink.ziip.championshipscore.command;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.BaseManager;
import ink.ziip.championshipscore.command.admin.AdminMainCommand;
import ink.ziip.championshipscore.command.admin.world.WorldTeleportSubCommand;
import ink.ziip.championshipscore.command.event.EventMainCommand;
import ink.ziip.championshipscore.command.finale.FinaleMainCommand;
import ink.ziip.championshipscore.command.game.GameMainCommand;
import ink.ziip.championshipscore.command.map.MapMainCommand;
import ink.ziip.championshipscore.command.rank.RankMainCommand;
import ink.ziip.championshipscore.command.spectate.SpectateSubCommand;
import ink.ziip.championshipscore.command.team.TeamMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandMap;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.SimpleCommandMap;

import java.lang.reflect.Field;
import java.util.logging.Level;

public class CommandManager extends BaseManager {
    private final PluginCommand corePluginCommand;

    private final java.util.function.Function<CorePlugin, BaseMainCommand> blueprints;

    public CommandManager(
            CorePlugin championshipsCore,
            java.util.function.Function<CorePlugin, BaseMainCommand> blueprints) {
        super(championshipsCore);
        this.blueprints = blueprints;
        this.corePluginCommand = Bukkit.getPluginCommand("cc");
    }

    @Override
    public void load() {
        MainCommand mainCommand = new MainCommand(plugin);

        mainCommand.addSubCommand(new TeamMainCommand(plugin));
        mainCommand.addSubCommand(new GameMainCommand(plugin));
        mainCommand.addSubCommand(new EventMainCommand(plugin));
        mainCommand.addSubCommand(new FinaleMainCommand(plugin));
        mainCommand.addSubCommand(new MapMainCommand(plugin, blueprints.apply(plugin)));
        mainCommand.addSubCommand(new SpectateSubCommand(plugin));
        mainCommand.addSubCommand(new RankMainCommand(plugin));
        mainCommand.addSubCommand(new AdminMainCommand(plugin));
        var world =
                new BaseMainCommand(
                        plugin,
                        "world",
                        MessageConfig.codeText("admin-world-main-command.constructor-1"),
                        MainCommand.ADMIN_PERMISSION);
        world.addSubCommand(new WorldTeleportSubCommand(plugin, "tp"));
        mainCommand.addSubCommand(world);
        mainCommand.addSubCommand(new VoteSubCommand(plugin));
        mainCommand.addSubCommand(new RulesSubCommand(plugin));
        mainCommand.addSubCommand(new SpawnSubCommand(plugin));
        mainCommand.addSubCommand(new PlaySubCommand(plugin));
        mainCommand.addSubCommand(new PartySubCommand(plugin));
        mainCommand.addSubCommand(new DailySubCommand(plugin));
        mainCommand.addSubCommand(new SwitchSubCommand(plugin));

        if (this.corePluginCommand != null) {
            this.corePluginCommand.setExecutor(mainCommand);
            this.corePluginCommand.setTabCompleter(mainCommand);
        }
    }

    @Override
    public void unload() {
        Field commandMapField;
        try {
            commandMapField = Bukkit.getServer().getClass().getDeclaredField("commandMap");
            commandMapField.setAccessible(true);
            CommandMap commandMap = (SimpleCommandMap) commandMapField.get(Bukkit.getServer());

            corePluginCommand.unregister(commandMap);
        } catch (Exception e) {
            plugin.getLogger()
                    .log(
                            Level.WARNING,
                            LogText.formatModuleLog(
                                    "Command",
                                    MessageConfig.codeText("command-manager.unload-1"),
                                    MessageConfig.codeText("command-manager.unload-2")),
                            e);
        }
    }
}

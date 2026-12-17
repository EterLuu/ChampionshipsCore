package ink.ziip.championshipscore.core.command;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.admin.AdminMainCommand;
import ink.ziip.championshipscore.core.command.admin.world.WorldTeleportSubCommand;
import ink.ziip.championshipscore.core.command.event.EventMainCommand;
import ink.ziip.championshipscore.core.command.finale.FinaleMainCommand;
import ink.ziip.championshipscore.core.command.game.GameMainCommand;
import ink.ziip.championshipscore.core.command.map.MapMainCommand;
import ink.ziip.championshipscore.core.command.rank.RankMainCommand;
import ink.ziip.championshipscore.core.command.spectate.SpectateSubCommand;
import ink.ziip.championshipscore.core.command.team.TeamMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.spi.game.CommandContributor;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandMap;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.SimpleCommandMap;

import java.lang.reflect.Field;
import java.util.logging.Level;

public class CommandManager extends BaseManager {
    private final PluginCommand corePluginCommand;

    private final CommandContributor<RuntimePlugin, BaseMainCommand> blueprints;

    public CommandManager(
            RuntimePlugin championshipsCore,
            CommandContributor<RuntimePlugin, BaseMainCommand> blueprints) {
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
        mainCommand.addSubCommand(new MapMainCommand(plugin, blueprints.create(plugin)));
        mainCommand.addSubCommand(new SpectateSubCommand(plugin));
        mainCommand.addSubCommand(new RankMainCommand(plugin));
        mainCommand.addSubCommand(new AdminMainCommand(plugin));
        var world =
                new BaseMainCommand(
                        plugin,
                        "world",
                        MessageConfig.codeText("admin.command.world.description"),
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
                                    MessageConfig.logText("logs.server.command.unload-tag"),
                                    MessageConfig.logText("logs.server.command.unregister-failed")),
                            e);
        }
    }
}

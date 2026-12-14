package ink.ziip.championshipscore.command.admin.world;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

public class AdminWorldMainCommand extends BaseMainCommand {
    public AdminWorldMainCommand(CorePlugin plugin) {
        super(plugin, "world", MessageConfig.codeText("admin-world-main-command.constructor-1"));
        addSubCommand(new WorldCreateSubCommand(plugin));
        addSubCommand(new WorldRenameSubCommand(plugin));
        addSubCommand(new WorldDeleteSubCommand(plugin));
        addSubCommand(new WorldUnloadSubCommand(plugin));
        addSubCommand(new WorldTeleportSubCommand(plugin));
        addSubCommand(new WorldListSubCommand(plugin));
        addSubCommand(new StudioSubCommand(plugin));
    }
}

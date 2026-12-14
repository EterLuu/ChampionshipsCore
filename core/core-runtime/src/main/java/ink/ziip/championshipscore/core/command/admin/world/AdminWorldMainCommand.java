package ink.ziip.championshipscore.core.command.admin.world;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public class AdminWorldMainCommand extends BaseMainCommand {
    public AdminWorldMainCommand(RuntimePlugin plugin) {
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

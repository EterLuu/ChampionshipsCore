package ink.ziip.championshipscore.games.buildmart.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

public final class BuildMartBlueprintMainCommand extends BaseMainCommand {
    public BuildMartBlueprintMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "blueprint",
                MessageConfig.codeText("studio.games.BuildMart.blueprint.command.description"));
        addSubCommand(new BuildMartBlueprintCreateSubCommand(plugin));
        addSubCommand(new BuildMartBlueprintAuditSubCommand(plugin, "audit"));
        addSubCommand(new BuildMartBlueprintAuditSubCommand(plugin, "preview"));
    }
}

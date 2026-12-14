package ink.ziip.championshipscore.command.map;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.command.BaseMainCommand;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

public final class BuildMartBlueprintMainCommand extends BaseMainCommand {
    public BuildMartBlueprintMainCommand(CorePlugin plugin) {
        super(
                plugin,
                "blueprint",
                MessageConfig.codeText("build-mart-blueprint-main-command.constructor-1"));
        addSubCommand(new BuildMartBlueprintCreateSubCommand(plugin));
        addSubCommand(new BuildMartBlueprintAuditSubCommand(plugin, "audit"));
        addSubCommand(new BuildMartBlueprintAuditSubCommand(plugin, "preview"));
    }
}

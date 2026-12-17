package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Canonical map-editing entry point. */
public final class MapMainCommand extends BaseMainCommand {
    public MapMainCommand(RuntimePlugin plugin, BaseMainCommand blueprints) {
        super(
                plugin,
                "map",
                MessageConfig.codeText("studio.command.description"),
                ADMIN_PERMISSION);
        addSubCommand(new MapEditSubCommand(plugin));
        addSubCommand(new MapCreateSubCommand(plugin));
        addSubCommand(new MapUpgradeWorldSubCommand(plugin));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "save",
                        MessageConfig.codeText("studio.template.save"),
                        MessageConfig.codeText("studio.template.save-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "exit",
                        MessageConfig.codeText("studio.template.exit"),
                        MessageConfig.codeText("studio.template.exit-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "discard",
                        MessageConfig.codeText("studio.template.discard"),
                        MessageConfig.codeText("studio.template.discard-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "tool",
                        MessageConfig.codeText("studio.template.tool"),
                        MessageConfig.codeText("studio.template.tool-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "draft",
                        MessageConfig.codeText("studio.template.draft"),
                        MessageConfig.codeText("studio.template.draft-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "publish",
                        MessageConfig.codeText("studio.template.publish"),
                        MessageConfig.codeText("studio.template.publish-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "rollback",
                        MessageConfig.codeText("studio.template.rollback"),
                        MessageConfig.codeText("studio.template.rollback-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "import",
                        MessageConfig.codeText("studio.template.import"),
                        MessageConfig.codeText("studio.template.import-usage")));
        addSubCommand(new MapRenameSubCommand(plugin));
        addSubCommand(blueprints);
    }

    @Override
    protected BaseMainCommand findSubCommand(String name) {
        return super.findSubCommand("blueprints".equalsIgnoreCase(name) ? "blueprint" : name);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0
                && sender instanceof Player player
                && player.hasPermission(ADMIN_PERMISSION)) {
            plugin.getPrepareSessionManager().openStudio(player);
            return true;
        }
        return super.onCommand(sender, command, label, args);
    }
}

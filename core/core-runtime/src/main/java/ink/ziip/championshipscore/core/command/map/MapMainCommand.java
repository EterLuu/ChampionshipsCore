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
                MessageConfig.codeText("map-main-command.constructor-1"),
                ADMIN_PERMISSION);
        addSubCommand(new MapEditSubCommand(plugin));
        addSubCommand(new MapCreateSubCommand(plugin));
        addSubCommand(new MapUpgradeWorldSubCommand(plugin));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "save",
                        MessageConfig.codeText("template-editor.save"),
                        MessageConfig.codeText("template-editor.save-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "exit",
                        MessageConfig.codeText("template-editor.exit"),
                        MessageConfig.codeText("template-editor.exit-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "discard",
                        MessageConfig.codeText("template-editor.discard"),
                        MessageConfig.codeText("template-editor.discard-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "tool",
                        MessageConfig.codeText("template-editor.tool"),
                        MessageConfig.codeText("template-editor.tool-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "draft",
                        MessageConfig.codeText("template-editor.draft"),
                        MessageConfig.codeText("template-editor.draft-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "publish",
                        MessageConfig.codeText("template-editor.publish"),
                        MessageConfig.codeText("template-editor.publish-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "rollback",
                        MessageConfig.codeText("template-editor.rollback"),
                        MessageConfig.codeText("template-editor.rollback-usage")));
        addSubCommand(
                new MapTemplateSubCommand(
                        plugin,
                        "import",
                        MessageConfig.codeText("template-editor.import"),
                        MessageConfig.codeText("template-editor.import-usage")));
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

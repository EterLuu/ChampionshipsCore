package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;

/** Canonical map-editing entry point. */
public final class MapMainCommand extends BaseMainCommand {
    public MapMainCommand(RuntimePlugin plugin, BaseMainCommand blueprints) {
        super(
                plugin,
                "map",
                MessageConfig.codeText("map-main-command.constructor-1"),
                ADMIN_PERMISSION);
        addSubCommand(new MapEditSubCommand(plugin));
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
}

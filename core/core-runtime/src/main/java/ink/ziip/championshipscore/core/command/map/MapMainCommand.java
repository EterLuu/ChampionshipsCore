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
        addSubCommand(new MapRenameSubCommand(plugin));
        addSubCommand(blueprints);
    }
}

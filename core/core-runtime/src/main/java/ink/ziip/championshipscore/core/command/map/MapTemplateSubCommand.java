package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.game.setup.StudioMapCatalog;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.util.*;

final class MapTemplateSubCommand extends BaseSubCommand {
    private final String action;

    MapTemplateSubCommand(RuntimePlugin plugin, String action, String description, String usage) {
        super(plugin, action, description, usage, ADMIN_PERMISSION);
        this.action = action;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        var editor = plugin.getPrepareSessionManager();
        boolean draft = action.equals("draft");
        if (action.equals("publish")) {
            boolean stay = args.length == 1 && args[0].equalsIgnoreCase("--stay");
            if (sender instanceof Player player && (args.length == 0 || stay))
                editor.saveEditor(player, true, stay);
            else sendUsage(sender);
            return true;
        }
        if (draft && args.length == 1 && args[0].equalsIgnoreCase("save")
                || action.equals("save")
                || action.equals("exit")
                || action.equals("tool")
                || action.equals("discard") && args.length == 0) {
            if (sender instanceof Player player && (draft || args.length == 0)) {
                switch (action) {
                    case "exit" -> editor.exitSession(player);
                    case "tool" -> editor.giveTools(player);
                    case "discard" -> editor.discardEditor(player);
                    default -> editor.saveEditor(player, false);
                }
            } else sendUsage(sender);
            return true;
        }
        int offset = draft ? 1 : 0;
        if (args.length != (draft || action.equals("import") ? 3 : 2)
                || draft && !args[0].equalsIgnoreCase("discard")) {
            sendUsage(sender);
            return true;
        }
        var game = GameTypeEnum.fromCommand(args[offset]);
        if (!TemplateConsumptionMode.isTemplateManaged(game)) {
            sendUsage(sender);
            return true;
        }
        String map = args[offset + 1];
        switch (action) {
            case "draft", "discard" -> editor.discardDraft(sender, game, map);
            case "rollback" -> editor.rollback(sender, game, map);
            case "import" -> editor.importWorld(sender, game, map, args[2]);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || Set.of("save", "exit", "tool").contains(action)) return List.of();
        if (action.equals("publish"))
            return args.length == 1 ? complete(List.of("--stay"), args[0]) : List.of();
        boolean draft = action.equals("draft");
        int offset = draft ? 1 : 0;
        if (draft && args.length == 1) return complete(List.of("save", "discard"), args[0]);
        if (draft && !args[0].equalsIgnoreCase("discard")) return List.of();
        if (args.length == offset + 1)
            return complete(
                    Arrays.stream(GameTypeEnum.values())
                            .filter(TemplateConsumptionMode::isTemplateManaged)
                            .map(GameTypeEnum::commandName)
                            .toList(),
                    args[offset]);
        if (args.length == offset + 2)
            return complete(
                    StudioMapCatalog.names(plugin, GameTypeEnum.fromCommand(args[offset])),
                    args[offset + 1]);
        if (action.equals("import") && args.length == 3)
            return complete(MapCreateSubCommand.worlds(plugin), args[2]);
        return List.of();
    }
}

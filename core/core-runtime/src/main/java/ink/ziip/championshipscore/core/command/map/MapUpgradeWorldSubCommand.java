package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.command.*;

import java.io.IOException;
import java.util.*;

final class MapUpgradeWorldSubCommand extends BaseSubCommand {
    private static final String ALL = "--all", DRY = "--dry-run";

    MapUpgradeWorldSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "upgrade-world",
                MessageConfig.codeText("template-editor.upgrade-world"),
                MessageConfig.codeText("template-editor.upgrade-usage"),
                ADMIN_PERMISSION);
    }

    private List<MapTemplateId> published(GameTypeEnum game) throws IOException {
        if (!TemplateConsumptionMode.isTemplateManaged(game)) return List.of();
        var store = plugin.getWorldManager().templates();
        List<MapTemplateId> result = new ArrayList<>();
        for (var id : store.listTemplates(game)) if (store.hasPublishedRevision(id)) result.add(id);
        return result;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean dry = args.length > 0 && DRY.equalsIgnoreCase(args[args.length - 1]);
        int n = args.length - (dry ? 1 : 0);
        List<MapTemplateId> ids = new ArrayList<>();
        try {
            if (n == 1 && ALL.equalsIgnoreCase(args[0])) {
                for (var game : GameTypeEnum.values()) ids.addAll(published(game));
            } else if (n == 2
                    && TemplateConsumptionMode.isTemplateManaged(
                            GameTypeEnum.fromCommand(args[0]))) {
                var id = new MapTemplateId(GameTypeEnum.fromCommand(args[0]), args[1]);
                if (plugin.getWorldManager().templates().hasPublishedRevision(id)) ids.add(id);
            } else {
                sendUsage(sender);
                return true;
            }
            if (ids.isEmpty())
                sender.sendMessage(MessageConfig.codeText("template-editor.upgrade-empty"));
            else plugin.getPrepareSessionManager().upgradeWorlds(sender, List.copyOf(ids), dry);
        } catch (IOException | IllegalArgumentException failure) {
            sender.sendMessage(MessageConfig.codeText("template-editor.failure"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            var games = new ArrayList<String>();
            games.add(ALL);
            for (var game : GameTypeEnum.values())
                if (TemplateConsumptionMode.isTemplateManaged(game)) games.add(game.commandName());
            return complete(games, args[0]);
        }
        if (args.length < 2) return List.of();
        boolean all = ALL.equalsIgnoreCase(args[0]);
        var game = GameTypeEnum.fromCommand(args[0]);
        if (!all && !TemplateConsumptionMode.isTemplateManaged(game)) return List.of();
        if (args.length == (all ? 2 : 3)) return complete(List.of(DRY), args[args.length - 1]);
        if (!all && args.length == 2) {
            try {
                return complete(published(game).stream().map(MapTemplateId::map).toList(), args[1]);
            } catch (IOException ignored) {
                return List.of();
            }
        }
        return List.of();
    }
}

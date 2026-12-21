package ink.ziip.championshipscore.core.command.map;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.StudioMapCatalog;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

import java.util.*;

public final class MapCreateSubCommand extends BaseSubCommand {
    public MapCreateSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "create",
                MessageConfig.codeText("studio.template.create"),
                MessageConfig.codeText("studio.template.create-usage"),
                ADMIN_PERMISSION);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        var game = args.length == 0 ? null : GameTypeEnum.fromCommand(args[0]);
        boolean clone = args.length == 4 && args[2].equalsIgnoreCase("--clone");
        boolean from = args.length == 4 && args[2].equalsIgnoreCase("--from-world");
        if (game == null
                || !ink.ziip.championshipscore.spi.world.TemplateConsumptionMode.isTemplateManaged(
                        game)
                || args.length != 2
                        && (!(clone || from) || !TemplateConsumptionMode.isTemplateManaged(game)))
            sendUsage(sender);
        else
            plugin.getPrepareSessionManager()
                    .createMap(
                            sender, game, args[1], clone ? args[3] : null, from ? args[3] : null);
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1)
            return complete(
                    Arrays.stream(GameTypeEnum.values())
                            .filter(
                                    ink.ziip.championshipscore.spi.world.TemplateConsumptionMode
                                            ::isTemplateManaged)
                            .map(GameTypeEnum::commandName)
                            .toList(),
                    args[0]);
        if (args.length < 3) return List.of();
        var game = GameTypeEnum.fromCommand(args[0]);
        if (!TemplateConsumptionMode.isTemplateManaged(game)) return List.of();
        if (args.length == 3) return complete(List.of("--clone", "--from-world"), args[2]);
        if (args.length == 4) {
            if (args[2].equalsIgnoreCase("--clone"))
                return complete(StudioMapCatalog.names(plugin, game), args[3]);
            if (args[2].equalsIgnoreCase("--from-world")) return complete(worlds(plugin), args[3]);
        }
        return List.of();
    }

    static List<String> worlds(RuntimePlugin plugin) {
        var worlds = plugin.getWorldManager();
        return worlds.getStoredWorldNames().stream()
                .filter(
                        name ->
                                WorldManager.isValidWorldName(name)
                                        && !EphemeralWorldClone.reserved(name)
                                        && !WorldManager.isManagedWorldName(name)
                                        && plugin.getServer().getWorld(name) == null
                                        && !worlds.virtualization().leased(name)
                                        && !worlds.virtualization().mounting(name)
                                        && !plugin.getGameManager().worldInUse(name)
                                        && java.nio.file.Files.isDirectory(
                                                worlds.getDimensionsContainer()
                                                        .toPath()
                                                        .resolve(name),
                                                java.nio.file.LinkOption.NOFOLLOW_LINKS))
                .toList();
    }
}

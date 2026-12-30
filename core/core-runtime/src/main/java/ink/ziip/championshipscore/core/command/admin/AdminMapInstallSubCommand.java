package ink.ziip.championshipscore.core.command.admin;

import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.StudioMapCatalog;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.command.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class AdminMapInstallSubCommand extends BaseSubCommand {
    private static final List<String> FLAGS = List.of("--publish", "--replace-draft");

    AdminMapInstallSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "map-install",
                MessageConfig.codeText("admin.command.map-install.description"),
                MessageConfig.codeText("admin.command.map-install.usage"),
                ADMIN_PERMISSION);
    }

    static MapInstallRequest parse(String[] args) {
        if (args.length < 3 || args.length > 5) return null;
        var game = GameTypeEnum.fromCommand(args[0]);
        var flags = Arrays.asList(args).subList(3, args.length);
        if (!TemplateConsumptionMode.isTemplateManaged(game)
                || !FLAGS.containsAll(flags)
                || new HashSet<>(flags).size() != flags.size()) return null;
        try {
            return new MapInstallRequest(
                    new MapTemplateId(game, args[1]),
                    args[2],
                    flags.contains("--publish"),
                    flags.contains("--replace-draft"));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        var request = parse(args);
        if (!ChampionshipPermissions.adminConsole(sender) || request == null) sendUsage(sender);
        else plugin.getPrepareSessionManager().installMap(sender, request);
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender, Command command, String label, String[] args) {
        if (!ChampionshipPermissions.adminConsole(sender)) return List.of();
        try {
            return switch (args.length) {
                case 1 ->
                        complete(
                                Arrays.stream(GameTypeEnum.values())
                                        .filter(TemplateConsumptionMode::isTemplateManaged)
                                        .map(GameTypeEnum::commandName)
                                        .toList(),
                                args[0]);
                case 2 -> complete(maps(GameTypeEnum.fromCommand(args[0])), args[1]);
                case 3 -> complete(sources(), args[2]);
                case 4 -> complete(FLAGS, args[3]);
                case 5 ->
                        complete(
                                FLAGS.stream().filter(flag -> !flag.equals(args[3])).toList(),
                                args[4]);
                default -> List.of();
            };
        } catch (IOException unavailable) {
            return List.of();
        }
    }

    private List<String> maps(GameTypeEnum game) {
        var names = new ArrayList<>(StudioMapCatalog.names(plugin, game));
        var lesson = MapTemplateId.RIPTIDE_INTRODUCTION;
        if (game == lesson.game()) names.add(lesson.map());
        return names;
    }

    private List<String> sources() throws IOException {
        var names = new ArrayList<String>();
        Path root = plugin.paths().incomingDir();
        if (!Files.isSymbolicLink(root.getParent())
                && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            try (var folders = Files.newDirectoryStream(root)) {
                for (var folder : folders) {
                    String name = folder.getFileName().toString();
                    if (MapInstallRequest.validFolder(name)
                            && Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)
                            && Files.isDirectory(folder.resolve("world"), LinkOption.NOFOLLOW_LINKS)
                            && Files.isRegularFile(
                                    folder.resolve("map.yml"), LinkOption.NOFOLLOW_LINKS))
                        names.add(name);
                }
            }
        }
        return names;
    }
}

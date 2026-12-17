package ink.ziip.championshipscore.games.buildmart.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.BuildMartMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.buildmart.BuildMartManager;
import ink.ziip.championshipscore.games.buildmart.blueprint.BlueprintBlock;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprintAuditor;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartCopperPolicy;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialManifest;
import ink.ziip.championshipscore.games.registry.GameModule;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Exports a WorldEdit selection into a Build Mart blueprint and refreshes the shared order pool.
 */
public final class BuildMartBlueprintCreateSubCommand extends BaseSubCommand {
    private static final int MAX_BLOCKS = 20000;
    private static final int MAX_SIZE = 7;

    public BuildMartBlueprintCreateSubCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "create",
                MessageConfig.codeText(
                        "studio.games.BuildMart.blueprint.command.create.description"),
                MessageConfig.codeText("studio.games.BuildMart.blueprint.command.create.usage"));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if ((args.length != 1 && args.length != 2) || !(sender instanceof Player player)) {
            sendUsage(sender);
            return true;
        }
        String name = args[0].toLowerCase(java.util.Locale.ROOT);
        Integer overriddenStars = null;
        if (args.length == 2) {
            try {
                overriddenStars = Integer.parseInt(args[1]);
            } catch (NumberFormatException exception) {
                sendUsage(sender);
                return true;
            }
            if (overriddenStars < 1 || overriddenStars > 5) {
                CoreMessages.sendAdminError(
                        sender, BuildMartMessages.BUILD_MART_BLUEPRINT_STARS_RANGE);
                return true;
            }
        }

        Vector[] selection;
        try {
            selection = plugin.getWorldEditManager().getPlayerSelection(player, true);
        } catch (Exception exception) {
            CoreMessages.sendAdminError(
                    sender, BuildMartMessages.BUILD_MART_BLUEPRINT_SELECTION_READ_FAILED);
            return true;
        }
        Vector min = Vector.getMinimum(selection[0], selection[1]);
        Vector max = Vector.getMaximum(selection[0], selection[1]);
        World world = player.getWorld();

        int sizeX = max.getBlockX() - min.getBlockX() + 1;
        int sizeY = max.getBlockY() - min.getBlockY() + 1;
        int sizeZ = max.getBlockZ() - min.getBlockZ() + 1;
        if (sizeY > MAX_SIZE) {
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_HEIGHT_LIMIT
                            .replace("%limit%", String.valueOf(MAX_SIZE))
                            .replace("%current%", String.valueOf(sizeY)));
            return true;
        }
        if (sizeX > MAX_SIZE || sizeZ > MAX_SIZE) {
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_FOOTPRINT_LIMIT
                            .replace("%limit%", String.valueOf(MAX_SIZE))
                            .replace("%x%", String.valueOf(sizeX))
                            .replace("%z%", String.valueOf(sizeZ)));
            return true;
        }

        List<String> blocks = new ArrayList<>();
        List<BlueprintBlock> blueprintBlocks = new ArrayList<>();
        for (int x = min.getBlockX(); x <= max.getBlockX(); x++) {
            for (int y = min.getBlockY(); y <= max.getBlockY(); y++) {
                for (int z = min.getBlockZ(); z <= max.getBlockZ(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType().isAir()) continue;
                    if (!block.getBlockData().isSupported(block.getLocation())) {
                        CoreMessages.sendAdminError(
                                sender,
                                BuildMartMessages.BUILD_MART_BLUEPRINT_SAVE_FAILED.replace(
                                        "%detail%",
                                        MessageConfig.codeText(
                                                "studio.games.BuildMart.blueprint.command.create.unsupported-block",
                                                x,
                                                y,
                                                z)));
                        return true;
                    }
                    int ox = x - min.getBlockX();
                    int oy = y - min.getBlockY();
                    int oz = z - min.getBlockZ();
                    org.bukkit.block.data.BlockData normalized =
                            BuildMartCopperPolicy.normalizeBlueprint(block.getBlockData());
                    blocks.add(ox + "," + oy + "," + oz + "=" + normalized.getAsString());
                    blueprintBlocks.add(new BlueprintBlock(ox, oy, oz, normalized.clone()));
                    if (blocks.size() > MAX_BLOCKS) {
                        CoreMessages.sendAdminError(
                                sender,
                                BuildMartMessages.BUILD_MART_BLUEPRINT_BLOCK_LIMIT.replace(
                                        "%limit%", String.valueOf(MAX_BLOCKS)));
                        return true;
                    }
                }
            }
        }
        if (blocks.isEmpty()) {
            CoreMessages.sendAdminError(
                    sender, BuildMartMessages.BUILD_MART_BLUEPRINT_EMPTY_SELECTION);
            return true;
        }

        BuildMartManager manager = plugin.getGameManager().manager(GameModule.BUILD_MART);
        BuildMartConfig config = BuildMartBlueprintAuditSubCommand.resolveConfig(manager, null);
        BuildMartMaterialManifest.AuditInventory inventory =
                config == null
                        ? new BuildMartMaterialManifest.AuditInventory(
                                false, java.util.Map.of(), java.util.Map.of())
                        : BuildMartMaterialManifest.readAuditInventory(config);
        BuildMartBlueprint preliminary = new BuildMartBlueprint(name, name, 1, blueprintBlocks);
        int suggestedStars =
                BuildMartBlueprintAuditor.audit(preliminary, inventory).suggestedStars();
        int stars = overriddenStars == null ? suggestedStars : overriddenStars;

        File dir = plugin.paths().buildMartBlueprintsDir().toFile();
        dir.mkdirs();
        File file = new File(dir, name + ".yml");
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("name", name);
        yaml.set("stars", stars);
        yaml.set("blocks", blocks);
        try {
            yaml.save(file);
        } catch (Exception exception) {
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_SAVE_FAILED.replace(
                            "%detail%", String.valueOf(exception.getMessage())));
            return true;
        }

        manager.reloadOrderPool();
        CoreMessages.sendAdminSuccess(
                sender,
                (overriddenStars == null
                                ? BuildMartMessages.BUILD_MART_BLUEPRINT_EXPORTED_AUTO
                                : BuildMartMessages.BUILD_MART_BLUEPRINT_EXPORTED_MANUAL)
                        .replace("%name%", name)
                        .replace("%stars%", String.valueOf(stars))
                        .replace("%blocks%", String.valueOf(blocks.size())));
        BuildMartBlueprint saved = manager.getOrderPool().byId(name);
        if (saved != null) {
            BuildMartBlueprintAuditor.Audit audit =
                    BuildMartBlueprintAuditor.audit(saved, inventory);
            BuildMartBlueprintAuditSubCommand.showAudit(sender, audit, config);
            if (overriddenStars != null && overriddenStars != suggestedStars) {
                CoreMessages.sendAdminError(
                        sender, BuildMartMessages.BUILD_MART_BLUEPRINT_OVERRIDE_NOT_SUGGESTED);
            }
        }
        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 2) return complete(List.of("1", "2", "3", "4", "5"), args[1]);
        return Collections.emptyList();
    }
}

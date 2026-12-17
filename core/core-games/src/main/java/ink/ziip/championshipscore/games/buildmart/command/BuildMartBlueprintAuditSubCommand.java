package ink.ziip.championshipscore.games.buildmart.command;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseSubCommand;
import ink.ziip.championshipscore.core.config.message.BuildMartMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.buildmart.BuildMartManager;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprintAuditor;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.model.BuildMartMaterialManifest;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * In-game single/all blueprint audit; "preview" is intentionally an alias of the same read-only
 * report.
 */
public final class BuildMartBlueprintAuditSubCommand extends BaseSubCommand {
    private static final int PAGE_SIZE = 10;

    public BuildMartBlueprintAuditSubCommand(RuntimePlugin plugin, String commandName) {
        super(
                plugin,
                commandName,
                MessageConfig.codeText(
                        "studio.games.BuildMart.blueprint.command.audit.description"),
                MessageConfig.codeText(
                        "studio.games.BuildMart.blueprint.command.audit.usage", commandName));
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length < 1 || args.length > 3) {
            sendUsage(sender);
            return true;
        }
        BuildMartManager manager = plugin.getGameManager().manager(GameModule.BUILD_MART);
        String areaName = args.length >= 2 && !isInteger(args[1]) ? args[1] : null;
        BuildMartConfig config = resolveConfig(manager, areaName);
        if (areaName != null && config == null) {
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_MAP_MISSING.replace("%map%", areaName));
            return true;
        }
        BuildMartMaterialManifest.AuditInventory inventory =
                config == null
                        ? new BuildMartMaterialManifest.AuditInventory(
                                false, java.util.Map.of(), java.util.Map.of())
                        : BuildMartMaterialManifest.readAuditInventory(config);

        if (args[0].equalsIgnoreCase("all")) {
            int pageArgument =
                    args.length == 3 ? 2 : args.length == 2 && isInteger(args[1]) ? 1 : -1;
            int page = pageArgument < 0 ? 1 : parsePage(args[pageArgument]);
            if (page < 1) {
                sendUsage(sender);
                return true;
            }
            showAll(sender, manager, inventory, config, page);
            return true;
        }

        if (args.length == 3) {
            sendUsage(sender);
            return true;
        }
        BuildMartBlueprint blueprint =
                manager.getOrderPool().byId(args[0].toLowerCase(Locale.ROOT));
        if (blueprint == null) {
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_MISSING.replace("%blueprint%", args[0]));
            return true;
        }
        var audit = BuildMartBlueprintAuditor.audit(blueprint, inventory);
        writeReport(config, List.of(audit));
        showAudit(sender, audit, config);
        return true;
    }

    private void writeReport(BuildMartConfig config, List<BuildMartBlueprintAuditor.Audit> audits) {
        if (!commandName.equals("audit")) return;
        var paths = plugin.paths();
        String map = config == null ? "" : config.getConfigName();
        plugin.getServer()
                .getScheduler()
                .runTaskAsynchronously(
                        plugin,
                        () -> {
                            try {
                                BuildMartBlueprintAuditor.writeReport(paths, map, audits);
                            } catch (java.io.IOException | RuntimeException e) {
                                plugin.getLogger()
                                        .log(
                                                java.util.logging.Level.WARNING,
                                                "Cannot save blueprint audit",
                                                e);
                            }
                        });
    }

    private void showAll(
            CommandSender sender,
            BuildMartManager manager,
            BuildMartMaterialManifest.AuditInventory inventory,
            BuildMartConfig config,
            int page) {
        List<BuildMartBlueprintAuditor.Audit> audits =
                manager.getOrderPool().getAll().stream()
                        .map(blueprint -> BuildMartBlueprintAuditor.audit(blueprint, inventory))
                        .sorted(
                                Comparator.comparingInt(
                                                BuildMartBlueprintAuditor.Audit::configuredStars)
                                        .thenComparingDouble(BuildMartBlueprintAuditor.Audit::score)
                                        .thenComparing(BuildMartBlueprintAuditor.Audit::name))
                        .toList();
        int pages = Math.max(1, (audits.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages) {
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_PAGE_OUT_OF_RANGE.replace(
                            "%pages%", String.valueOf(pages)));
            return;
        }
        writeReport(config, audits);
        long covered =
                audits.stream().filter(BuildMartBlueprintAuditor.Audit::fullyCovered).count();
        long mismatched =
                audits.stream().filter(a -> a.configuredStars() != a.suggestedStars()).count();
        String map =
                config == null
                        ? MessageConfig.codeText(
                                "studio.games.BuildMart.blueprint.command.audit.manifest-missing")
                        : config.getAreaName();
        CoreMessages.sendAdminInfo(
                sender,
                BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_HEADER
                        .replace("%map%", map)
                        .replace("%page%", String.valueOf(page))
                        .replace("%pages%", String.valueOf(pages)));
        CoreMessages.sendAdminInfo(
                sender,
                BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_SUMMARY
                        .replace("%total%", String.valueOf(audits.size()))
                        .replace("%covered%", String.valueOf(covered))
                        .replace("%mismatched%", String.valueOf(mismatched)));
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(audits.size(), from + PAGE_SIZE);
        for (BuildMartBlueprintAuditor.Audit audit : audits.subList(from, to)) {
            String coverage =
                    !audit.coverageChecked()
                            ? "?"
                            : audit.fullyCovered()
                                    ? "✓"
                                    : MessageConfig.codeText(
                                            "studio.games.BuildMart.blueprint.command.audit.missing-materials",
                                            audit.uncoveredMaterials().size());
            String stars =
                    audit.configuredStars() == audit.suggestedStars()
                            ? BuildMartMessages.BUILD_MART_BLUEPRINT_STARS_SAME.replace(
                                    "%stars%", String.valueOf(audit.configuredStars()))
                            : BuildMartMessages.BUILD_MART_BLUEPRINT_STARS_CHANGED
                                    .replace(
                                            "%configured%", String.valueOf(audit.configuredStars()))
                                    .replace("%suggested%", String.valueOf(audit.suggestedStars()));
            CoreMessages.sendAdminInfo(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_ROW
                            .replace("%name%", audit.name())
                            .replace("%stars%", stars)
                            .replace("%score%", String.valueOf(audit.score()))
                            .replace("%blocks%", String.valueOf(audit.blocks()))
                            .replace("%coverage%", coverage));
        }
    }

    static void showAudit(
            CommandSender sender, BuildMartBlueprintAuditor.Audit audit, BuildMartConfig config) {
        CoreMessages.sendAdminInfo(
                sender,
                BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_TITLE
                        .replace("%name%", audit.name())
                        .replace("%configured%", String.valueOf(audit.configuredStars()))
                        .replace("%suggested%", String.valueOf(audit.suggestedStars()))
                        .replace("%score%", String.valueOf(audit.score())));
        CoreMessages.sendAdminInfo(
                sender,
                BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_STRUCTURE
                        .replace("%blocks%", String.valueOf(audit.blocks()))
                        .replace("%materials%", String.valueOf(audit.uniqueMaterials()))
                        .replace("%dimensions%", audit.dimensions())
                        .replace("%components%", String.valueOf(audit.components())));
        CoreMessages.sendAdminInfo(
                sender,
                BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_STATE
                        .replace("%stateful%", String.valueOf(audit.statefulBlocks()))
                        .replace("%directional%", String.valueOf(audit.directionalBlocks()))
                        .replace("%complex%", String.valueOf(audit.complexStateBlocks()))
                        .replace("%strict%", String.valueOf(audit.strictConnectableBlocks())));
        if (!audit.coverageChecked()) {
            CoreMessages.sendAdminError(
                    sender,
                    config == null
                            ? BuildMartMessages.BUILD_MART_BLUEPRINT_COVERAGE_NO_MAP
                            : BuildMartMessages.BUILD_MART_BLUEPRINT_COVERAGE_NO_ZONES);
        } else {
            String islands =
                    audit.materialIslands().isEmpty()
                            ? "-"
                            : audit.materialIslands().stream()
                                    .map(island -> island.displayName())
                                    .collect(Collectors.joining("、"));
            CoreMessages.sendAdminInfo(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_MATERIALS
                            .replace("%direct%", String.valueOf(audit.directMaterials()))
                            .replace("%craftable%", String.valueOf(audit.craftableMaterials()))
                            .replace("%islands%", islands));
            if (audit.uncoveredMaterials().isEmpty()) {
                CoreMessages.sendAdminSuccess(
                        sender, BuildMartMessages.BUILD_MART_BLUEPRINT_COVERAGE_FULL);
            } else {
                CoreMessages.sendAdminError(
                        sender,
                        BuildMartMessages.BUILD_MART_BLUEPRINT_COVERAGE_UNCOVERED.replace(
                                "%materials%",
                                audit.uncoveredMaterials().stream()
                                        .map(Material::getKey)
                                        .map(key -> key.getKey())
                                        .collect(Collectors.joining("、"))));
            }
        }
        for (String warning : audit.warnings())
            CoreMessages.sendAdminError(
                    sender,
                    BuildMartMessages.BUILD_MART_BLUEPRINT_AUDIT_WARNING.replace(
                            "%warning%", warning));
    }

    static @Nullable BuildMartConfig resolveConfig(
            BuildMartManager manager, @Nullable String requested) {
        if (requested != null) {
            var area = manager.getArea(requested);
            return area == null ? null : area.getGameConfig();
        }
        return manager.getAreaNameList().stream()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .findFirst()
                .map(manager::getArea)
                .map(area -> area.getGameConfig())
                .orElse(null);
    }

    private static boolean isInteger(String value) {
        try {
            Integer.parseInt(value);
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static int parsePage(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (!plugin.getGameManager().isGameEnabled(GameTypeEnum.BuildMart)) return List.of();
        BuildMartManager manager = plugin.getGameManager().manager(GameModule.BUILD_MART);
        if (args.length == 1) {
            List<String> values = new ArrayList<>();
            values.add("all");
            manager.getOrderPool().getAll().stream()
                    .map(BuildMartBlueprint::getId)
                    .forEach(values::add);
            return complete(values, args[0]);
        }
        if (args.length == 2) {
            List<String> values = new ArrayList<>(enabledAreaNames(GameTypeEnum.BuildMart));
            if (args[0].equalsIgnoreCase("all")) values.add("1");
            return complete(values, args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("all"))
            return complete(List.of("1"), args[2]);
        return List.of();
    }
}

package ink.ziip.championshipscore.games.buildmart;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.blueprint.BinaryBlueprintCodec;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartBlueprint;
import ink.ziip.championshipscore.games.buildmart.blueprint.BuildMartOrderPool;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.runtime.BuildMartSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import lombok.Getter;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Owns the Build Mart maps. Per-map configs live in templates; shared blueprints live in {@code
 * games/buildmart/blueprints/}.
 */
public class BuildMartManager
        extends ArenaSlotManager<BuildMartConfig, ArenaSlot<BuildMartConfig>> {
    /** Shared blueprint pool (normal + golden), loaded once and read by every area's library. */
    @Getter private BuildMartOrderPool orderPool = new BuildMartOrderPool();

    @Override
    public java.util.Map<String, BinaryBlueprintCodec.Blueprint> exportBlueprints() {
        return orderPool.getAll().stream()
                .collect(
                        Collectors.toUnmodifiableMap(
                                blueprint -> blueprint.getId(), blueprint -> blueprint.binary()));
    }

    public BuildMartManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    /** Default world name for a Build Mart map that owns its physical world. */
    public static String worldNameFor(String mapName) {
        return "buildmart_" + mapName;
    }

    @Override
    public void load() {
        File blueprintsFolder = plugin.paths().buildMartBlueprintsDir().toFile();
        blueprintsFolder.mkdirs();
        copyExampleBlueprints(blueprintsFolder);
        orderPool = BuildMartOrderPool.load(plugin);

        loadTemplateDefinitions(
                GameTypeEnum.BuildMart,
                name -> {
                    var config = new BuildMartConfig(plugin, name);
                    config.initializeActiveTemplate(GameTypeEnum.BuildMart);
                    if (!loadConfiguredWorld(GameTypeEnum.BuildMart, config)) return;

                    ArenaSlot<BuildMartConfig> area = createSlot(config);
                    areas.put(name, area);
                });
    }

    /** Names of the bundled starter blueprints written out when the blueprints folder is empty. */
    private static final String[] EXAMPLE_BLUEPRINTS = {
        "example_cross.yml", "example_hut.yml", "example_golden_tower.yml"
    };

    /**
     * Seeds {@code blueprintsFolder} with the bundled example blueprints, but only when it is
     * empty.
     */
    private void copyExampleBlueprints(File blueprintsFolder) {
        String[] existing =
                blueprintsFolder.list(
                        (d, n) ->
                                n.toLowerCase().endsWith(".yml")
                                        || (n.endsWith(".ccbp")
                                                && !new File(
                                                                d,
                                                                n.substring(0, n.length() - 5)
                                                                        + ".yml")
                                                        .exists()));
        if (existing != null && existing.length > 0) return;
        for (String name : EXAMPLE_BLUEPRINTS) {
            File target = new File(blueprintsFolder, name);
            if (target.exists()) continue;
            try (InputStream in = plugin.getResource("buildmart/blueprints/" + name)) {
                if (in != null) Files.copy(in, target.toPath());
            } catch (Exception e) {
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "BuildMart",
                                        MessageConfig.codeText(
                                                "build-mart-manager.copy-example-blueprints-2"),
                                        MessageConfig.codeText(
                                                "build-mart-manager.copy-example-blueprints-3",
                                                name,
                                                e.getMessage())));
            }
        }
    }

    /**
     * Re-scans {@code games/buildmart/blueprints} into the shared pool (after a blueprint is
     * exported).
     */
    public void reloadOrderPool() {
        File blueprintsFolder = plugin.paths().buildMartBlueprintsDir().toFile();
        blueprintsFolder.mkdirs();
        orderPool = BuildMartOrderPool.load(plugin);
    }

    public void updateBlueprint(BuildMartBlueprint blueprint) {
        orderPool = orderPool.withBlueprint(blueprint);
    }

    @Override
    protected boolean createAreaDraft(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        BuildMartConfig buildMartConfig = new BuildMartConfig(plugin, name);
        if (!createTemplateDraft(GameTypeEnum.BuildMart, buildMartConfig, "")) return false;

        ArenaSlot<BuildMartConfig> newArea = createSlot(buildMartConfig);
        ArenaSlot<BuildMartConfig> buildMartArea = areas.putIfAbsent(name, newArea);
        if (buildMartArea != null) {
            newArea.dispose();
        }

        return buildMartArea == null;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String worldName) {
        if (areas.containsKey(name)) return false;
        BuildMartConfig config = new BuildMartConfig(plugin, name);
        config.initializeActiveTemplate(GameTypeEnum.BuildMart);
        if (!worldName.equals(config.getConfiguredWorld())) return false;
        ArenaSlot<BuildMartConfig> area = createSlot(config);
        areas.put(name, area);
        return true;
    }

    public ArenaSlot<BuildMartConfig> createSlot(BuildMartConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.BuildMart,
                config,
                0,
                c -> BuildMartSession.layout(c, 0),
                BuildMartSession::new);
    }
}

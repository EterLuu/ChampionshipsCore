package ink.ziip.championshipscore.games.iamnotarobot;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.JointPlaza;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotArea;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.SliderMaps;
import ink.ziip.championshipscore.games.prepare.RobotPrepareFlow;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Bukkit;
import org.bukkit.World;

import java.io.File;
import java.io.IOException;
import java.util.List;

public final class RobotManager extends BaseGameInstanceManager<RobotArea> {
    private static final String PRESET = "verification";
    private static final String PRESET_WORLD = "robot_verification";

    private boolean pendingPreset;
    private final SliderMaps sliderMaps;

    @Override
    protected java.util.Set<String> registeredNames() {
        return pendingPreset ? java.util.Set.of(PRESET) : super.registeredNames();
    }

    @Override
    public void demandMap(String name) {
        if (!pendingPreset || !PRESET.equals(name)) return;
        // The first-install preset generates an empty world and has no template to stage.
        try (var preset =
                plugin.getWorldManager().virtualization().acquire(List.of(PRESET_WORLD))) {
            if (!preset.ready().isDone() || preset.ready().isCompletedExceptionally())
                plugin.getLogger()
                        .warning(
                                LogText.formatModuleLog(
                                        "Robot",
                                        MessageConfig.codeText("robot-manager.preset"),
                                        MessageConfig.codeText("robot-manager.unavailable")));
        }
    }

    public RobotManager(RuntimePlugin plugin) {
        super(plugin);
        sliderMaps = new SliderMaps(plugin);
    }

    @Override
    public synchronized void clearAreas() {
        if (pendingPreset) plugin.getWorldManager().virtualization().forget(PRESET_WORLD);
        pendingPreset = false;
        super.clearAreas();
        sliderMaps.unload();
    }

    @Override
    public void load() {
        File folder = new File(plugin.getDataFolder(), "iamnotarobot/areas");
        for (String resource :
                List.of(
                        VerificationCourse.STRUCTURE,
                        EntryTrack.STRUCTURE,
                        WarehouseRoom.STRUCTURE,
                        SliderHall.STRUCTURE,
                        JointPlaza.STRUCTURE))
            if (!new File(plugin.getDataFolder(), resource).isFile())
                plugin.saveResource(resource, false);
        boolean install =
                !folder.exists()
                        && Bukkit.getWorld(PRESET_WORLD) == null
                        && !plugin.getWorldManager().getWorldFolder(PRESET_WORLD).exists();
        if (!install) loadMapDefinitions(folder, this::loadDefinition);
        if (install && CCConfig.lazyArenaLoading(plugin)) {
            pendingPreset = true;
            plugin.getWorldManager()
                    .virtualization()
                    .register(
                            PRESET_WORLD,
                            () -> {
                                if (!plugin.getWorldManager()
                                        .loadWorld(PRESET_WORLD, World.Environment.NORMAL, false))
                                    return false;
                                pendingPreset = false;
                                installPreset();
                                return true;
                            });
        } else if (install) installPreset();
        var verification = Bukkit.getWorld(PRESET_WORLD);
        if (verification != null) checkMapInterval(verification);
    }

    private void installPreset() {
        if (addArea(PRESET, PRESET_WORLD)) {
            var config = getArea(PRESET).getGameConfig();
            var world = Bukkit.getWorld(PRESET_WORLD);
            try {
                int lanes = config.getLanes();
                RobotPrepareFlow.configureLanes(plugin, world, config, lanes);
                config.recordLaneLayout(lanes);
                world.save();
                if (!config.markPreparePublished())
                    throw new IOException("Could not persist published verification map");
                plugin.getLogger()
                        .info(
                                LogText.formatModuleLog(
                                        "Robot",
                                        MessageConfig.codeText("robot-manager.preset"),
                                        MessageConfig.codeText(
                                                "robot-manager.published",
                                                PRESET,
                                                config.getLanes())));
            } catch (IOException failure) {
                throw new IllegalStateException(
                        "Could not install verification course; map remains a draft", failure);
            }
        }
    }

    public void checkMapInterval(World world) {
        String setting =
                "maps.item-frame-cursor-update-interval @ "
                        + world.getWorldPath().resolve("paper-world.yml");
        try {
            // Bukkit does not expose the effective, merged per-dimension Paper configuration.
            var level = world.getClass().getMethod("getHandle").invoke(world);
            var config = level.getClass().getMethod("paperConfig").invoke(level);
            var maps = config.getClass().getField("maps").get(config);
            int interval = maps.getClass().getField("itemFrameCursorUpdateInterval").getInt(maps);
            logMapInterval(plugin.getLogger(), setting, interval);
        } catch (ReflectiveOperationException failure) {
            plugin.getLogger()
                    .warning(
                            LogText.formatModuleLog(
                                    "Robot",
                                    MessageConfig.codeText("robot-manager.slider"),
                                    MessageConfig.codeText("robot-manager.check-failed", setting)));
        }
    }

    static void logMapInterval(java.util.logging.Logger logger, String setting, int interval) {
        String detail =
                interval > 0
                        ? MessageConfig.codeText("robot-manager.poll-enabled", interval, setting)
                        : MessageConfig.codeText("robot-manager.poll-disabled", interval, setting);
        logger.log(
                interval > 0 ? java.util.logging.Level.WARNING : java.util.logging.Level.INFO,
                LogText.formatModuleLog(
                        "Robot", MessageConfig.codeText("robot-manager.slider"), detail));
    }

    private void loadDefinition(String name, File file) {
        if (!file.isFile()) throw new IllegalStateException("Missing verification map: " + file);
        RobotConfig config = new RobotConfig(plugin, name);
        if (!config.initializeConfigurationChecked(plugin.getFolder())) return;
        String world = config.getConfiguredWorld();
        boolean published =
                plugin.getWorldManager()
                        .published(new MapTemplateId(GameTypeEnum.IAmNotARobot, name));
        if (!published
                && config.isPreparePublished()
                && !world.isBlank()
                && Bukkit.getWorld(world) == null
                && !plugin.getWorldManager().getWorldFolder(world).isDirectory())
            throw new IllegalStateException("Published verification world is missing: " + world);
        if (!published && !world.isBlank() && !loadArenaWorld(world)) return;
        registerMapInstances(name, List.of(new RobotArea(plugin, config, sliderMaps)));
    }

    @Override
    public synchronized boolean bindMapWorld(String name, World world) {
        var area = getArea(name);
        if (area == null) return false;
        var config = area.getGameConfig();
        if (config.isWorldLocked() && !world.getName().equals(config.getConfiguredWorld()))
            return false;
        return super.bindMapWorld(name, world);
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        if (world == null) world = "";
        RobotConfig config = new RobotConfig(plugin, name);
        // A rejected definition still owns its name until an operator resolves the file.
        if (areas.containsKey(name)
                || java.nio.file.Files.exists(plugin.getFolder().resolve(config.getFileName()))
                || (!world.isBlank() && !loadArenaWorld(world))) return false;
        if (!config.createDraft(plugin.getFolder(), world)) return false;
        registerMapInstances(name, List.of(new RobotArea(plugin, config, sliderMaps)));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        if (areas.containsKey(name)) return false;
        loadDefinition(
                name, new File(plugin.getDataFolder(), "iamnotarobot/areas/" + name + ".yml"));
        return areas.containsKey(name);
    }
}

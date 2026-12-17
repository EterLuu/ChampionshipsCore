package ink.ziip.championshipscore.games.iamnotarobot;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.BaseConfigurationFile;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.game.venue.*;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.games.iamnotarobot.config.RobotConfig;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.EntryTrack;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.JointPlaza;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.SliderHall;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.VerificationCourse;
import ink.ziip.championshipscore.games.iamnotarobot.geometry.WarehouseRoom;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.RobotSession;
import ink.ziip.championshipscore.games.iamnotarobot.runtime.SliderMaps;
import ink.ziip.championshipscore.games.prepare.RobotPrepareFlow;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import java.util.logging.Level;

public final class RobotManager extends ArenaSlotManager<RobotConfig, ArenaSlot<RobotConfig>> {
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
                                        MessageConfig.logText(
                                                "logs.games.IAmNotARobot.manager.preset"),
                                        MessageConfig.logText(
                                                "logs.games.IAmNotARobot.manager.unavailable")));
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
        for (String resource :
                List.of(
                        VerificationCourse.STRUCTURE,
                        EntryTrack.STRUCTURE,
                        WarehouseRoom.STRUCTURE,
                        SliderHall.STRUCTURE,
                        JointPlaza.STRUCTURE))
            BaseConfigurationFile.seedResource(
                    plugin, resource, plugin.paths().robotStructureFile(resource));
        loadTemplateDefinitions(GameTypeEnum.IAmNotARobot, this::loadDefinition);
        boolean install =
                !Files.exists(
                                plugin.paths()
                                        .templatesDir()
                                        .resolve(
                                                MapTemplateId.gameDirectory(
                                                        GameTypeEnum.IAmNotARobot)))
                        && Bukkit.getWorld(PRESET_WORLD) == null
                        && !plugin.getWorldManager().getWorldFolder(PRESET_WORLD).exists();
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
                var id = new MapTemplateId(GameTypeEnum.IAmNotARobot, PRESET);
                var store = plugin.getWorldManager().templates();
                var source = world.getWorldFolder().toPath();
                var regions = TemplateGeometry.regions(source);
                var assets = config.mapAssetsDir().toPath();
                store.publishRevision(
                        id,
                        source,
                        config.configFile(),
                        Files.isDirectory(assets) ? assets : null,
                        TemplateConsumptionMode.defaultFor(id.game()),
                        world.getEnvironment(),
                        regions.baseX(),
                        regions.baseZ(),
                        TemplateGeometry.bounds(id.game(), config.getConfiguration()),
                        revision -> {
                            if (!config.initializeTemplateConfiguration(
                                    store.revisionConfigFile(id, revision.currentRevision()),
                                    store.revisionAssetsDir(id, revision.currentRevision())))
                                throw new IOException("Cannot activate verification");
                        });
                plugin.getLogger()
                        .info(
                                LogText.formatModuleLog(
                                        "Robot",
                                        MessageConfig.logText(
                                                "logs.games.IAmNotARobot.manager.preset"),
                                        MessageConfig.logText(
                                                "logs.games.IAmNotARobot.manager.published",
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
                                    MessageConfig.logText("logs.games.IAmNotARobot.manager.slider"),
                                    MessageConfig.logText(
                                            "logs.games.IAmNotARobot.manager.check-failed",
                                            setting)));
        }
    }

    static void logMapInterval(java.util.logging.Logger logger, String setting, int interval) {
        String detail =
                interval > 0
                        ? MessageConfig.logText(
                                "logs.games.IAmNotARobot.manager.poll-enabled", interval, setting)
                        : MessageConfig.logText(
                                "logs.games.IAmNotARobot.manager.poll-disabled", interval, setting);
        logger.log(
                interval > 0 ? Level.WARNING : Level.INFO,
                LogText.formatModuleLog(
                        "Robot",
                        MessageConfig.logText("logs.games.IAmNotARobot.manager.slider"),
                        detail));
    }

    private void loadDefinition(String name) {
        RobotConfig config = new RobotConfig(plugin, name);
        try {
            config.initializeActiveTemplate(GameTypeEnum.IAmNotARobot);
        } catch (java.io.UncheckedIOException e) {
            plugin.getLogger().log(Level.SEVERE, "Invalid verification map " + name, e);
            return;
        }
        registerMapInstances(name, List.of(createSlot(config)));
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        if (world == null) world = "";
        RobotConfig config = new RobotConfig(plugin, name);
        // A rejected definition still owns its name until an operator resolves the file.
        if (areas.containsKey(name)
                || Files.exists(
                        plugin.paths()
                                .templatesDir()
                                .resolve(MapTemplateId.gameDirectory(GameTypeEnum.IAmNotARobot))
                                .resolve(name))) return false;
        if (!createTemplateDraft(GameTypeEnum.IAmNotARobot, config, world)) return false;
        registerMapInstances(name, List.of(createSlot(config)));
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        if (areas.containsKey(name)) return false;
        loadDefinition(name);
        return areas.containsKey(name);
    }

    private static TeamLaneVenue layout(RobotConfig config) {
        var grid = VerificationCourse.VENUE_GRID;
        var size = VerificationCourse.VENUE_SIZE;
        var origin = grid.origin(0);
        var source =
                new SingleArenaVenue(
                        List.of(),
                        null,
                        at ->
                                size != null
                                        && at.getWorld() != null
                                        && at.getWorld().getName().equals(config.runtimeWorldName())
                                        && at.toVector()
                                                .isInAABB(origin, origin.clone().add(size)));
        return new TeamLaneVenue(grid, config.getLanes(), source);
    }

    public ArenaSlot<RobotConfig> createSlot(RobotConfig config) {
        return new ArenaSlot<>(
                plugin,
                GameTypeEnum.IAmNotARobot,
                config,
                0,
                RobotManager::layout,
                request -> new RobotSession(request, sliderMaps)) {
            @Override
            public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
                return getGameConfig().isPrepareReady()
                        && teams != null
                        && teams.stream().noneMatch(Objects::isNull)
                        && players != null
                        && teams.stream()
                                .allMatch(
                                        t -> {
                                            long active =
                                                    t.getMembers().stream()
                                                            .filter(players::contains)
                                                            .count();
                                            return active >= 1 && active <= EntryTrack.COUNT;
                                        })
                        && super.tryStartGame(teams, players);
            }

            @Override
            public void onWorldMounted() {
                checkMapInterval(getWorld());
            }

            @Override
            protected Location resolveParticipantIntroductionSpawn(Player player) {
                if (activeSession() instanceof RobotSession session) {
                    var point = session.entrySpawn(player);
                    if (point != null) return point;
                }
                return super.resolveParticipantIntroductionSpawn(player);
            }

            @Override
            protected void teleportIntroductionParticipants(Location spawn) {
                if (activeSession() instanceof RobotSession session
                        && getGameConfig().getIntroductionSpawnPoint() == null)
                    session.teleportToEntries();
                else super.teleportIntroductionParticipants(spawn);
            }
        };
    }
}

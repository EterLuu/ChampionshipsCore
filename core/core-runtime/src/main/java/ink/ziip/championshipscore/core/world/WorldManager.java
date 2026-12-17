package ink.ziip.championshipscore.core.world;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.RuntimeWorldProtectionListener;
import ink.ziip.championshipscore.core.world.template.TemplateRuntimeService;
import ink.ziip.championshipscore.core.world.template.TemplateWorldFormat;
import ink.ziip.championshipscore.core.world.template.TemplateWorldInspector;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoWorldRules;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.WanderingTrader;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * Modified under <a href="https://github.com/lukasvdgaag/SkyWarsReloaded/">SkyWarsReloaded</a>
 *
 * @author lukasvdgaag
 */
public class WorldManager extends BaseManager {
    private static final List<World.Environment> SUPPORTED_ENVIRONMENTS =
            List.of(World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END);

    public static final List<String> ENVIRONMENTS =
            SUPPORTED_ENVIRONMENTS.stream()
                    .map(environment -> environment.name().toLowerCase(Locale.ROOT))
                    .toList();

    public static World.Environment parseEnvironment(String name) {
        return SUPPORTED_ENVIRONMENTS.stream()
                .filter(environment -> environment.name().equalsIgnoreCase(name))
                .findFirst()
                .orElse(null);
    }

    public static final String BINGO_OVERWORLD = "bingo";
    public static final String BINGO_NETHER = "bingo_nether";
    public static final String BINGO_END = "bingo_the_end";
    private static final Set<String> BINGO_WORLD_NAMES =
            Set.of(BINGO_OVERWORLD, BINGO_NETHER, BINGO_END);
    private static final int MAX_REPAIR_BACKUPS = 8;
    private static final Pattern REPAIR_BACKUP = Pattern.compile("paper-world-([0-9]{13})\\.yml");

    private final Set<String> preparedWorlds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile File dimensions;
    private volatile File mainFolder;

    /** Snapshot Bukkit-only paths before dispatching the first file operation. */
    public java.util.function.BooleanSupplier staging(String name, Path template) {
        Path target = getWorldFolder(name).toPath();
        var live =
                plugin.getServer().getWorlds().stream()
                        .map(w -> w.getWorldFolder().toPath())
                        .toList();
        return () ->
                prepareWorldForFirstLoad(name)
                        && (template == null || stageInitialTemplate(name, template, target, live));
    }

    public void registerArena(
            String name,
            World.Environment environment,
            boolean bingo,
            Path template,
            java.util.function.BooleanSupplier current) {
        virtualization.register(
                name,
                () -> staging(name, template),
                () -> current.getAsBoolean() && mountArena(name, environment, bingo));
    }

    /** Names of worlds loaded through {@link #loadWorld}; feeding {@link ArenaWorldListener}. */
    private final Set<String> arenaWorlds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public int loadedArenaCount() {
        return arenaWorlds.size();
    }

    private final WorldVirtualizationService virtualization;
    private final EphemeralWorldClone clones = new EphemeralWorldClone(this);

    void reportCleanupFailure(String name, IOException failure) {
        plugin.getLogger().log(Level.SEVERE, "Failed to remove clone " + name, failure);
    }

    private volatile TemplateWorldFormat.Server serverFormat = new TemplateWorldFormat.Server(0, 0);

    public TemplateWorldFormat.Server serverFormat() {
        return serverFormat;
    }

    public boolean cloneWithLinks() {
        return plugin.getConfigurationManager()
                .getCCConfig()
                .snapshot()
                .worldVirtualization()
                .ephemeralCowCloning();
    }

    public EphemeralWorldClone clones() {
        return clones;
    }

    World loaded(String name) {
        return plugin.getServer().getWorld(name);
    }

    private org.bukkit.scheduler.BukkitTask idleTask;

    public WorldVirtualizationService virtualization() {
        return virtualization;
    }

    private boolean protectedWorld(String name) {
        World world = plugin.getServer().getWorld(name);
        return world == null
                || isMainWorld(world)
                || !world.getPlayers().isEmpty()
                || plugin.getGameManager().worldInUse(name)
                || plugin.getPrepareSessionManager().usesWorld(name);
    }

    public boolean mountArena(String name, World.Environment environment, boolean bingo) {
        boolean ok =
                bingo ? loadBingoWorld(name, environment) : loadWorld(name, environment, false);
        if (!ok) return false;
        boolean refreshed = false;
        try {
            refreshed = plugin.getGameManager().refreshWorld(name);
            return refreshed;
        } finally {
            if (!refreshed) unloadForRestore(name, false);
        }
    }

    private final ArenaWorldListener arenaListener;
    private final RuntimeWorldProtectionListener runtimeListener;
    private MapTemplateStore templates;
    private TemplateRuntimeService templateRuntime;

    public synchronized MapTemplateStore templates() {
        if (templates == null)
            templates =
                    new MapTemplateStore(plugin.paths().root(), () -> serverFormat.dataVersion());
        return templates;
    }

    /** A broken published revision must fail admission, never redirect it to the draft. */
    public boolean published(MapTemplateId id) {
        try {
            return templates().readManifest(id).filter(m -> m.currentRevision() > 0).isPresent();
        } catch (java.io.IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    public synchronized TemplateRuntimeService templateRuntime() {
        if (templateRuntime == null)
            templateRuntime =
                    new TemplateRuntimeService(
                            templates(),
                            virtualization,
                            clones,
                            task -> plugin.getServer().getScheduler().runTask(plugin, task),
                            plugin.getLogger());

        return templateRuntime;
    }

    void forgetPreparation(String name) {
        preparedWorlds.remove(name.toLowerCase(Locale.ROOT));
    }

    private boolean unloadIdleWorld(String name) {
        if (EphemeralWorldClone.runtime(name))
            return templateRuntime != null && templateRuntime.retireIdle(name);
        return unloadWorld(name, true);
    }

    private boolean featureSeedReferenceLoaded;
    private Set<String> currentFeatureSeedKeys;

    public WorldManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        virtualization =
                new WorldVirtualizationService(
                        name -> plugin.getServer().getWorld(name) != null,
                        this::protectedWorld,
                        this::unloadIdleWorld,
                        () -> System.nanoTime() / 1_000_000_000L,
                        task ->
                                plugin.getServer()
                                        .getScheduler()
                                        .runTaskAsynchronously(plugin, task),
                        task -> plugin.getServer().getScheduler().runTask(plugin, task));
        runtimeListener = new RuntimeWorldProtectionListener(plugin);
        this.arenaListener = new ArenaWorldListener(championshipsCore, this);
    }

    @Override
    public void load() {
        World lobby = CCConfig.lobbyLocation() == null ? null : CCConfig.lobbyLocation().getWorld();
        if (lobby == null && !Bukkit.getWorlds().isEmpty()) lobby = Bukkit.getWorlds().get(0);
        if (lobby == null) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText("logs.server.world.load-1"),
                                    MessageConfig.logText("logs.server.world.load-2")));
            return;
        }

        dimensions = getDimensionsContainer();
        mainFolder = Bukkit.getWorlds().getFirst().getWorldFolder();
        try {
            serverFormat =
                    new TemplateWorldFormat.Server(
                            Bukkit.getUnsafe().getDataVersion(),
                            TemplateWorldInspector.paperVersion(mainFolder.toPath()));
        } catch (IOException invalid) {
            throw new java.io.UncheckedIOException(invalid);
        }
        // The lobby is Paper's normal level-name world. CC configures it but never creates/unloads
        // it.
        // WorldGuard remains responsible for its protected regions and the dedicated PvP region.
        lobby.setDifficulty(Difficulty.PEACEFUL);
        lobby.setSpawnFlags(false, true);
        lobby.setAutoSave(true);
        lobby.setGameRule(GameRules.SPAWN_MOBS, true);
        disableWanderingTraders(lobby);
        lobby.setGameRule(GameRules.PVP, true);
        lobby.setGameRule(GameRules.SEND_COMMAND_FEEDBACK, false);
        lobby.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        lobby.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        var settings =
                plugin.getConfigurationManager().getCCConfig().snapshot().worldVirtualization();
        plugin.getLogger()
                .info(
                        LogText.formatModuleLog(
                                "WorldManager",
                                MessageConfig.logText("logs.server.world.load-1"),
                                MessageConfig.logText(
                                        "logs.server.world.startup",
                                        lobby.getName(),
                                        settings.lazyArenaLoading() ? "LAZY" : "EAGER",
                                        settings.idleUnloadSeconds(),
                                        settings.ephemeralCowCloning())));

        arenaListener.register();
        runtimeListener.register();
        idleTask =
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(
                                plugin,
                                () -> {
                                    if (templateRuntime != null) templateRuntime.retryRetirements();
                                    var current =
                                            plugin.getConfigurationManager()
                                                    .getCCConfig()
                                                    .snapshot()
                                                    .worldVirtualization();
                                    virtualization.unloadIdle(
                                            Math.max(1, current.idleUnloadSeconds()),
                                            name ->
                                                    current.lazyArenaLoading()
                                                            || EphemeralWorldClone.runtime(name));
                                },
                                20L,
                                20L);
    }

    @Override
    public void unload() {
        if (idleTask != null) idleTask.cancel();
        runtimeListener.unRegister();
        if (templateRuntime != null) templateRuntime.drain();
        virtualization.clear();
        clones.drain();
        arenaListener.unRegister();
        arenaWorlds.clear();
        // The main lobby is server-owned and must stay loaded.
    }

    /**
     * The on-disk parent directory that holds every world folder. Since MC 26.1 custom worlds are
     * stored as dimensions under {@code <level>/dimensions/minecraft/} instead of as top-level
     * folders in the server container, so {@link org.bukkit.Server#getWorldContainer()} no longer
     * points at them. The main world is always loaded and always first, so its folder's parent is
     * the common parent of every world dimension. Must be called on the main thread.
     */
    public File getDimensionsContainer() {
        return dimensions != null
                ? dimensions
                : Bukkit.getWorlds().get(0).getWorldFolder().getParentFile();
    }

    /**
     * Resolves the on-disk folder for {@code worldName} under the MC 26.1+ dimensions layout,
     * working even when that world is not loaded. Folder names are lower-cased with spaces replaced
     * by underscores, matching how the server names dimension folders.
     */
    public File getWorldFolder(String worldName) {
        String folder = worldName.toLowerCase(Locale.ENGLISH).replace(' ', '_');
        return new File(getDimensionsContainer(), folder);
    }

    /**
     * Loads an arena world with the standard minigame profile. Existing chunks are preserved; new
     * chunks are void. Natural mob/animal spawning is disabled, while entities deliberately spawned
     * by game code and non-mob map entities remain available. Environmental mobs stored in the map
     * are removed as their entities load, including chunks already loaded at registration time.
     *
     * @return true when the world was loaded successfully
     */
    public boolean loadWorld(String worldName, World.Environment environment, boolean readOnly) {
        if (!preparedWorlds.contains(worldName.toLowerCase(Locale.ENGLISH))
                && !prepareWorldForFirstLoad(worldName)) return false;

        WorldCreator worldCreator = new WorldCreator(worldName);
        worldCreator.environment(environment);
        worldCreator.generateStructures(false);
        worldCreator.generator(new VoidChunkGenerator());

        World world = worldCreator.createWorld();

        if (world == null) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText("logs.server.world.load-world-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.load-world-2", worldName)));
            return false;
        }

        world.setDifficulty(org.bukkit.Difficulty.NORMAL);
        world.setSpawnFlags(false, false);
        world.setStorm(false);
        world.setThundering(false);
        world.setWeatherDuration(Integer.MAX_VALUE);
        world.setAutoSave(!readOnly && !EphemeralWorldClone.reserved(worldName));

        world.setGameRule(GameRules.PVP, true);
        world.setGameRule(GameRules.SEND_COMMAND_FEEDBACK, false);
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setGameRule(GameRules.SPAWN_MONSTERS, false);
        world.setGameRule(GameRules.SPAWN_PATROLS, false);
        world.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        world.setGameRule(GameRules.SPAWN_WARDENS, false);
        world.setGameRule(GameRules.SPAWNER_BLOCKS_WORK, false);
        world.setGameRule(GameRules.RAIDS, false);
        disableWanderingTraders(world);
        world.setGameRule(GameRules.MOB_GRIEFING, true);
        world.setGameRule(GameRules.SHOW_DEATH_MESSAGES, false);
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        world.setGameRule(GameRules.ADVANCE_TIME, false);
        world.setGameRule(GameRules.LOCATOR_BAR, false);
        // All server-managed worlds use the immediate-respawn flow. This keeps lobby and arena
        // behavior consistent with Bingo and games that configure the rule explicitly.
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        plugin.getLogger()
                .log(
                        Level.INFO,
                        LogText.formatModuleLog(
                                "WorldManager",
                                MessageConfig.logText("logs.server.world.load-world-1"),
                                MessageConfig.logText(
                                        "logs.server.world.load-world-3",
                                        worldName,
                                        world.getAllowMonsters(),
                                        world.getAllowAnimals(),
                                        world.getGameRuleValue(GameRules.SPAWN_MOBS))));
        arenaWorlds.add(world.getName());
        arenaListener.removeLeftovers(world, world.getEntities());
        return true;
    }

    /**
     * Loads one Bingo dimension with vanilla terrain and survival spawning. Bingo cards explicitly
     * include animal and hostile-mob objectives, so it intentionally does not use the arena
     * profile.
     */
    public boolean loadBingoWorld(String worldName, World.Environment environment) {
        if (!preparedWorlds.contains(worldName.toLowerCase(Locale.ENGLISH))
                && !prepareWorldForFirstLoad(worldName)) return false;

        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            WorldCreator creator = new WorldCreator(worldName);
            creator.environment(environment);
            world = creator.createWorld();
        }
        if (world == null) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "Bingo",
                                    MessageConfig.logText("logs.server.world.load-bingo-world-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.load-bingo-world-2", worldName)));
            return false;
        }

        // BingoWorldRules owns Bingo's survival-specific gamerules, including its intentional
        // immediate-respawn setting; do not override that policy with the ordinary arena default.
        BingoWorldRules.configure(world);
        BingoWorldRules.applyPhase(world, BingoWorldRules.Phase.RUNNING, false);
        arenaWorlds.remove(world.getName());
        plugin.getLogger()
                .log(
                        Level.INFO,
                        LogText.formatModuleLog(
                                "Bingo",
                                MessageConfig.logText("logs.server.world.load-bingo-world-1"),
                                MessageConfig.logText(
                                        "logs.server.world.load-bingo-world-3",
                                        worldName,
                                        environment,
                                        world.getAllowMonsters(),
                                        world.getAllowAnimals(),
                                        world.getGameRuleValue(GameRules.SPAWN_MOBS))));
        return true;
    }

    /**
     * Wandering traders are not part of any lobby or minigame and can otherwise persist across
     * world reloads even after natural spawning is disabled. The gamerule blocks future spawns;
     * removing loaded traders also cleans up entities created before this policy was applied.
     */
    private void disableWanderingTraders(World world) {
        world.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        for (WanderingTrader trader : world.getEntitiesByClass(WanderingTrader.class)) {
            trader.remove();
        }
    }

    public static boolean isBingoWorldName(String name) {
        return name != null && BINGO_WORLD_NAMES.contains(name);
    }

    public static boolean isBingoWorld(World world) {
        return world != null && isBingoWorldName(world.getName());
    }

    public static World.Environment getBingoEnvironment(String worldName) {
        if (BINGO_OVERWORLD.equals(worldName)) return World.Environment.NORMAL;
        if (BINGO_NETHER.equals(worldName)) return World.Environment.NETHER;
        if (BINGO_END.equals(worldName)) return World.Environment.THE_END;
        return null;
    }

    /** Resolves the server-owned main world without relying on a hard-coded world name. */
    public World getMainWorld() {
        World lobby = CCConfig.lobbyLocation() == null ? null : CCConfig.lobbyLocation().getWorld();
        if (lobby != null) return lobby;
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    public boolean isMainWorld(World world) {
        World mainWorld = getMainWorld();
        return world != null && mainWorld != null && world.getUID().equals(mainWorld.getUID());
    }

    public List<String> getLoadedWorldNames() {
        List<String> names = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) names.add(world.getName());
        Collections.sort(names);
        return names;
    }

    /**
     * Returns worlds known either to Bukkit or to the MC 26.1+ custom-dimension directory. Built-in
     * dimension folders belong to the server's main level and are not separate Bukkit worlds.
     */
    public List<String> getStoredWorldNames() {
        Set<String> names = new LinkedHashSet<>(getLoadedWorldNames());
        File[] folders = getDimensionsContainer().listFiles(File::isDirectory);
        if (folders != null) {
            Set<String> builtInDimensions = Set.of("overworld", "the_nether", "the_end");
            for (File folder : folders) {
                if (!builtInDimensions.contains(folder.getName())) names.add(folder.getName());
            }
        }
        List<String> sorted = new ArrayList<>(names);
        Collections.sort(sorted);
        return sorted;
    }

    public static boolean isValidWorldName(String worldName) {
        return worldName != null && worldName.matches("[A-Za-z0-9_-]+");
    }

    /**
     * Repairs stale Paper feature-seed entries in both a published map template and its existing
     * world before that world's first ChampionshipsCore load in this server process. Only the
     * affected paper-world.yml is backed up before each repair.
     */
    public synchronized boolean prepareWorldForFirstLoad(String worldName) {
        String key = worldName.toLowerCase(Locale.ENGLISH);
        if (preparedWorlds.contains(key)) return true;

        File template = new File(plugin.paths().legacyMapsDir().toFile(), worldName);
        if (!repairPaperWorldConfiguration(worldName, "maps", template)
                || !repairPaperWorldConfiguration(worldName, "worlds", getWorldFolder(worldName))) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText(
                                            "logs.server.world.prepare-world-for-first-load-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.prepare-world-for-first-load-2",
                                            worldName)));
            return false;
        }

        preparedWorlds.add(key);
        return true;
    }

    boolean repairPaperWorldConfiguration(String worldName, String category, File worldDirectory) {
        File configFile = new File(worldDirectory, "paper-world.yml");
        if (!configFile.isFile()) return true;

        YamlConfiguration config = new YamlConfiguration();
        config.options().parseComments(true);
        try {
            config.load(configFile);
        } catch (IOException | InvalidConfigurationException exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText(
                                            "logs.server.world.prepare-world-for-first-load-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.repair-paper-world-configuration-1",
                                            configFile.getPath())),
                            exception);
            return false;
        }

        ConfigurationSection features = config.getConfigurationSection("feature-seeds.features");
        if (features == null || features.getKeys(false).isEmpty()) return true;

        Set<String> referenceKeys = getCurrentFeatureSeedKeys();
        Set<String> staleKeys = new LinkedHashSet<>(features.getKeys(false));
        if (referenceKeys != null) staleKeys.removeAll(referenceKeys);
        if (staleKeys.isEmpty()) return true;

        Path backup;
        try {
            Path directory =
                    plugin.paths().worldRepairBackupsDir().resolve(category).resolve(worldName);
            backup = backupPaperConfiguration(configFile.toPath(), directory);
        } catch (IOException failure) {
            plugin.getLogger()
                    .log(Level.SEVERE, "Cannot back up Paper configuration " + configFile, failure);
            return false;
        }

        Map<String, Object> repairedFeatures = new LinkedHashMap<>(features.getValues(false));
        staleKeys.forEach(repairedFeatures::remove);
        if (repairedFeatures.isEmpty()) {
            config.set("feature-seeds.features", null);
            ConfigurationSection featureSeeds = config.getConfigurationSection("feature-seeds");
            if (featureSeeds != null && featureSeeds.getKeys(false).isEmpty())
                config.set("feature-seeds", null);
        } else {
            config.set("feature-seeds.features", repairedFeatures);
        }

        try {
            saveYamlAtomically(config, configFile);
        } catch (IOException exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText(
                                            "logs.server.world.prepare-world-for-first-load-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.repair-paper-world-configuration-2",
                                            configFile.getPath())),
                            exception);
            return false;
        }

        plugin.getLogger()
                .log(
                        Level.WARNING,
                        LogText.formatModuleLog(
                                "WorldManager",
                                MessageConfig.logText(
                                        "logs.server.world.prepare-world-for-first-load-1"),
                                MessageConfig.logText(
                                        "logs.server.world.repair-paper-world-configuration-3",
                                        worldName,
                                        category,
                                        staleKeys.size(),
                                        backup,
                                        String.join(",", staleKeys))));
        return true;
    }

    /**
     * Uses the already-loaded main world's Paper config as the registry snapshot for this process.
     */
    private Set<String> getCurrentFeatureSeedKeys() {
        if (featureSeedReferenceLoaded) return currentFeatureSeedKeys;
        featureSeedReferenceLoaded = true;

        if (mainFolder != null) {
            File referenceFile = new File(mainFolder, "paper-world.yml");
            YamlConfiguration reference = new YamlConfiguration();
            try {
                reference.load(referenceFile);
                ConfigurationSection features =
                        reference.getConfigurationSection("feature-seeds.features");
                if (features != null && !features.getKeys(false).isEmpty()) {
                    currentFeatureSeedKeys = Set.copyOf(features.getKeys(false));
                    return currentFeatureSeedKeys;
                }
            } catch (IOException | InvalidConfigurationException exception) {
                plugin.getLogger()
                        .log(
                                Level.WARNING,
                                LogText.formatModuleLog(
                                        "WorldManager",
                                        MessageConfig.logText(
                                                "logs.server.world.prepare-world-for-first-load-1"),
                                        MessageConfig.logText(
                                                "logs.server.world.get-current-feature-seed-keys-1",
                                                referenceFile.getPath())),
                                exception);
            }
        }

        plugin.getLogger()
                .log(
                        Level.WARNING,
                        LogText.formatModuleLog(
                                "WorldManager",
                                MessageConfig.logText(
                                        "logs.server.world.prepare-world-for-first-load-1"),
                                MessageConfig.logText(
                                        "logs.server.world.get-current-feature-seed-keys-2")));
        currentFeatureSeedKeys = null;
        return null;
    }

    private static Path backupPaperConfiguration(Path source, Path directory) throws IOException {
        Files.createDirectories(directory);
        List<Path> previous;
        try (var files = Files.list(directory)) {
            previous =
                    files.filter(
                                    path ->
                                            REPAIR_BACKUP
                                                    .matcher(path.getFileName().toString())
                                                    .matches())
                            .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                            .sorted(Comparator.reverseOrder())
                            .toList();
        }
        // Keep chronological names even with several repairs in the same millisecond.
        long timestamp = System.currentTimeMillis();
        if (!previous.isEmpty()) {
            var newest = REPAIR_BACKUP.matcher(previous.getFirst().getFileName().toString());
            if (newest.matches())
                timestamp = Math.max(timestamp, Long.parseLong(newest.group(1)) + 1);
        }
        Path backup = directory.resolve("paper-world-" + timestamp + ".yml");
        Files.copy(source, backup);
        for (int i = MAX_REPAIR_BACKUPS - 1; i < previous.size(); i++)
            Files.delete(previous.get(i));
        return backup;
    }

    private void saveYamlAtomically(YamlConfiguration config, File target) throws IOException {
        Path targetPath = target.toPath();
        Path temporary =
                targetPath.resolveSibling(target.getName() + ".cc-repair-" + UUID.randomUUID());
        try {
            config.save(temporary.toFile());
            try {
                Files.move(
                        temporary,
                        targetPath,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, targetPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private boolean stageInitialTemplate(String name, Path source, Path target, List<Path> live) {
        if (!isValidWorldName(name) || EphemeralWorldClone.reserved(name)) return false;
        Path staged = target.resolveSibling(".stage-" + UUID.randomUUID());
        Path previous = target.resolveSibling(".previous-" + UUID.randomUUID());
        try {
            if (Files.isSymbolicLink(target)
                    || Set.of("overworld", "the_nether", "the_end")
                            .contains(target.getFileName().toString())) return false;
            for (Path loaded : live)
                if (Files.exists(target) && Files.isSameFile(loaded, target)) return false;
            EphemeralWorldClone.copyTemplate(source, staged, false);
            boolean existing = Files.exists(target);
            if (existing) Files.move(target, previous);
            try {
                Files.move(staged, target);
            } catch (IOException failure) {
                if (existing) Files.move(previous, target);
                throw failure;
            }
            if (existing) EphemeralWorldClone.deleteTree(previous);
            return true;
        } catch (IOException failure) {
            plugin.getLogger().log(Level.SEVERE, "Template staging failed: " + name, failure);
            return false;
        } finally {
            try {
                if (Files.exists(staged)) EphemeralWorldClone.deleteTree(staged);
            } catch (IOException error) {
                plugin.getLogger().log(Level.WARNING, "Staging cleanup failed", error);
            }
        }
    }

    public boolean copyWorldFiles(File source, File target) {
        try {
            if (EphemeralWorldClone.isWorldIdentity(source.toPath())
                    || List.of("session.dat", "session.lock").contains(source.getName()))
                return true;
            if (!source.exists()) throw new FileNotFoundException(source.getPath());

            if (source.isDirectory()) {
                if (!target.isDirectory() && !target.mkdirs())
                    throw new IOException(
                            MessageConfig.logText(
                                    "logs.server.world.copy-world-files-4", target.getPath()));
                String[] files = source.list();
                if (files == null)
                    throw new IOException(
                            MessageConfig.logText(
                                    "logs.server.world.copy-world-files-5", source.getPath()));
                for (String file : files) {
                    File srcFile = new File(source, file);
                    File destFile = new File(target, file);
                    if (!copyWorldFiles(srcFile, destFile)) return false;
                }
            } else {
                try (java.io.InputStream in = new java.io.FileInputStream(source);
                        OutputStream out = new java.io.FileOutputStream(target)) {
                    byte[] buffer = new byte[64 * 1024];
                    int length;
                    while ((length = in.read(buffer)) > 0) out.write(buffer, 0, length);
                }
            }
            return true;
        } catch (FileNotFoundException e) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText("logs.server.world.copy-world-files-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.copy-world-files-2",
                                            source.getPath(),
                                            target.getPath())),
                            e);
        } catch (IOException e) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText("logs.server.world.copy-world-files-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.copy-world-files-3",
                                            source.getPath(),
                                            target.getPath())),
                            e);
        }
        return false;
    }

    /** Moves an unloaded world directory without replacing an existing destination. */
    public boolean renameWorldFiles(String oldWorldName, String newWorldName) {
        return moveDirectory(getWorldFolder(oldWorldName), getWorldFolder(newWorldName));
    }

    /**
     * Moves a related directory, such as a prepared map template, without replacing its
     * destination.
     */
    public boolean moveDirectory(File source, File target) {
        if (!source.isDirectory() || target.exists()) return false;
        try {
            Files.move(source.toPath(), target.toPath());
            return true;
        } catch (IOException exception) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatModuleLog(
                                    "WorldManager",
                                    MessageConfig.logText("logs.server.world.move-directory-1"),
                                    MessageConfig.logText(
                                            "logs.server.world.move-directory-2",
                                            source.getPath(),
                                            target.getPath())),
                            exception);
            return false;
        }
    }

    public boolean unloadWorld(String worldName, boolean save) {
        if (virtualization.leased(worldName) || virtualization.mounting(worldName)) return false;
        if (save
                && EphemeralWorldClone.runtime(worldName)
                && virtualization.names().contains(worldName)) return unloadIdleWorld(worldName);
        return unloadPhysicalWorld(worldName, save);
    }

    /** A map reset replaces its own physical world without releasing the logical reservation. */
    public boolean unloadForRestore(String worldName, boolean save) {
        return unloadPhysicalWorld(worldName, save);
    }

    private boolean unloadPhysicalWorld(String worldName, boolean save) {
        World world = plugin.getServer().getWorld(worldName);

        if (world == null || isMainWorld(world)) return false;

        for (Player player : new ArrayList<>(world.getPlayers()))
            player.teleport(
                    TeleportPositions.getScatteredLobbyLocation(CCConfig.lobbyLocation(), player));
        boolean unloaded =
                plugin.getServer()
                        .unloadWorld(
                                world,
                                save
                                        && (!EphemeralWorldClone.reserved(world.getName())
                                                || world.getName().startsWith("draft_upgrade_")));
        if (unloaded) arenaWorlds.remove(world.getName());
        return unloaded;
    }

    /**
     * True for worlds loaded through {@link #loadWorld} with the arena profile (void, no natural
     * spawns).
     */
    public boolean isArenaWorld(World world) {
        return world != null
                && !EphemeralWorldClone.edit(world.getName())
                && (arenaWorlds.contains(world.getName())
                        || EphemeralWorldClone.runtime(world.getName()));
    }

    public boolean deleteWorldFiles(File path) {
        boolean deleted = true;
        if (path.exists()) {
            File[] files = path.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        deleted &= deleteWorldFiles(file);
                    } else {
                        deleted &= file.delete();
                    }
                }
            }
        }
        return (!path.exists() || path.delete()) && deleted;
    }
}

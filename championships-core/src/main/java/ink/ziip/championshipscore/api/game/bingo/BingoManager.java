package ink.ziip.championshipscore.api.game.bingo;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.bingo.config.BingoConfig;
import ink.ziip.championshipscore.api.game.bingo.config.DailyVoteSettings;
import ink.ziip.championshipscore.api.game.bingo.execution.BingoExecutionMode;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoContent;
import ink.ziip.championshipscore.api.game.bingo.gui.CardItemListener;
import ink.ziip.championshipscore.api.game.bingo.gui.CardMenuListener;
import ink.ziip.championshipscore.api.game.bingo.mechanics.BingoCompassListener;
import ink.ziip.championshipscore.api.game.bingo.mechanics.BingoStarterKit;
import ink.ziip.championshipscore.api.game.bingo.runtime.BingoArea;
import ink.ziip.championshipscore.api.game.bingo.task.TaskGenerator;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TagFilterLoader;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TagFilters;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TaskPoolLoader;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TaskPoolSpec;
import ink.ziip.championshipscore.api.game.bingo.task.pool.Tierlist;
import ink.ziip.championshipscore.api.game.bingo.task.pool.TierlistLoader;
import ink.ziip.championshipscore.api.game.bingo.util.MessageService;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.configuration.config.BaseConfigurationFile;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.logging.LogText;
import ink.ziip.championshipscore.platform.bukkit.bingo.BingoPortalRouter;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.TaskImageAtlas;
import ink.ziip.championshipscore.util.world.WorldManager;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Owns the bingo areas and the one-time bingo subsystem init: localisation, the card pool / tier
 * list / tag filters, the map-render image atlas, and the global GUI + portal listeners. Per-area
 * configs live in {@code plugin/bingo/areas/*.yml}; the rest of the bingo data (config.yml, lang,
 * cards, tags, tierlists) lives directly under {@code plugin/bingo/}.
 */
public class BingoManager extends BaseGameInstanceManager<BingoArea> {
    private MessageService messageService;
    private CardItemListener cardItemListener;
    private BingoCompassListener compassListener;
    private final List<Listener> globalListeners = new ArrayList<>();
    private final Map<String, BingoConfig> remoteAreaConfigs = new ConcurrentHashMap<>();
    private volatile TaskGenerator taskGenerator;
    private long contentGeneration;

    private record Content(
            TaskPoolSpec pool,
            Tierlist tiers,
            TagFilters filters,
            int[] weights,
            DailyVoteSettings votes) {}

    private BingoExecutionMode configuredExecutionMode;
    private volatile DailyVoteSettings dailyVoteSettings =
            DailyVoteSettings.from(new YamlConfiguration());

    public BingoManager(ChampionshipsCore championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        contentGeneration++;
        taskGenerator = null;
        configuredExecutionMode = parseExecutionMode(CCConfig.BINGO_EXECUTION_MODE);
        File bingoDir = new File(plugin.getDataFolder(), "bingo");
        bingoDir.mkdirs();
        YamlConfiguration config = loadGlobalConfig(bingoDir);
        if (config == null) return;
        dailyVoteSettings = DailyVoteSettings.from(config);

        // Localisation must exist before any area renders task names.
        messageService =
                new MessageService(
                        plugin,
                        config.getString("prefix", ""),
                        config.getString("locale", "zh_CN"));

        boolean remote = remoteExecutionConfigured();
        if (!remote) {
            boolean worldsReady =
                    loadBingoWorld(WorldManager.BINGO_OVERWORLD, World.Environment.NORMAL);
            worldsReady &= loadBingoWorld(WorldManager.BINGO_NETHER, World.Environment.NETHER);
            worldsReady &= loadBingoWorld(WorldManager.BINGO_END, World.Environment.THE_END);
            if (!worldsReady) {
                plugin.getLogger()
                        .severe(
                                LogText.formatGameLog(
                                        GameTypeEnum.Bingo,
                                        "-",
                                        MessageConfig.codeText("bingo-manager.load-1"),
                                        MessageConfig.codeText("bingo-manager.load-2"),
                                        MessageConfig.codeText("bingo-manager.load-3")));
                return;
            }
        }
        if (!remote) {
            // Global GUI + portal listeners are execution-plane features and remain local-only.
            registerGlobal(new CardMenuListener());
            cardItemListener = new CardItemListener(plugin);
            cardItemListener.register();
            compassListener = new BingoCompassListener(plugin);
            compassListener.register();
            registerGlobal(new BingoPortalRouter("bingo"));
        }

        // Register map instances before deferring the expensive card-pool/image initialization.
        // This
        // makes the area visible to commands and schedules as soon as the persistent worlds are
        // ready.
        if (remote) loadRemoteAreaConfigs(new File(bingoDir, "areas"));
        else loadAreas(new File(bingoDir, "areas"));

        // Defer pool/atlas initialization to the first tick, when advancements, recipes and the map
        // palette are all available.
        long generation = contentGeneration;
        deferMapLoad(
                () -> {
                    if (generation != contentGeneration) return;
                    installContent(readContent(config));
                    if (!remote) TaskImageAtlas.ensureLoaded();
                });
    }

    /** Reloads the Bingo language and objective sources after active matches have been reset. */
    public CompletionStage<Boolean> reloadContentConfiguration() {
        if (messageService == null) return CompletableFuture.completedFuture(true);
        contentGeneration++;
        taskGenerator = null;
        long generation = contentGeneration;
        MessageService service = messageService;
        return CompletableFuture.supplyAsync(
                        () -> {
                            YamlConfiguration config =
                                    loadGlobalConfig(new File(plugin.getDataFolder(), "bingo"));
                            if (config == null) return null;
                            service.reload(
                                    config.getString("prefix", ""),
                                    config.getString("locale", "zh_CN"));
                            return readContent(config);
                        },
                        command -> Bukkit.getScheduler().runTaskAsynchronously(plugin, command))
                .thenApplyAsync(
                        content ->
                                content != null
                                        && generation == contentGeneration
                                        && messageService == service
                                        && installContent(content),
                        command -> Bukkit.getScheduler().runTask(plugin, command))
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.SEVERE,
                                            LogText.formatGameLog(
                                                    GameTypeEnum.Bingo,
                                                    "-",
                                                    MessageConfig.codeText(
                                                            "bingo-manager.reload-content-configuration-1"),
                                                    MessageConfig.codeText(
                                                            "bingo-manager.reload-content-configuration-2"),
                                                    MessageConfig.codeText(
                                                            "bingo-manager.reload-content-configuration-3")),
                                            failure);
                            return false;
                        });
    }

    private Content readContent(@NotNull YamlConfiguration config) {
        var tiers = TierlistLoader.load(plugin, config.getString("cards.tierlist", "default"));
        var filters = TagFilterLoader.load(plugin, config);
        String selected = config.getString("cards.selected", "default");
        TaskPoolSpec spec = TaskPoolLoader.load(plugin, selected);
        if (remoteExecutionConfigured()) {
            int total = spec.entries().size();
            spec = RemoteBingoContent.filter(spec);
            plugin.getLogger()
                    .info(
                            "Remote Bingo content baseline=26.3; kept="
                                    + spec.entries().size()
                                    + "; excluded="
                                    + (total - spec.entries().size()));
        }
        return new Content(
                spec,
                tiers,
                filters,
                readDifficultyWeights(config),
                DailyVoteSettings.from(config));
    }

    /** Only the primary thread may resolve advancements against the Bukkit registry. */
    private boolean installContent(Content content) {
        var generator =
                new TaskGenerator(
                        content.pool().toPool(content.tiers()),
                        content.filters(),
                        content.weights(),
                        TaskGenerator.craftingResults(),
                        BingoStarterKit::trivialises);
        if (generator.isEmpty()) return false;
        dailyVoteSettings = content.votes();
        taskGenerator = generator;
        return true;
    }

    private void loadRemoteAreaConfigs(File areasFolder) {
        loadMapDefinitions(
                areasFolder,
                (name, file) -> {
                    BingoConfig config = new BingoConfig(plugin, name);
                    config.initializeConfiguration(plugin.getFolder());
                    remoteAreaConfigs.put(name, config);
                });
    }

    public boolean remoteExecutionConfigured() {
        BingoExecutionMode configured = configuredExecutionMode;
        if (configured != null) return configured == BingoExecutionMode.REMOTE;
        return parseExecutionMode(CCConfig.BINGO_EXECUTION_MODE) == BingoExecutionMode.REMOTE;
    }

    private static BingoExecutionMode parseExecutionMode(String value) {
        try {
            return BingoExecutionMode.valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ignored) {
            return BingoExecutionMode.LOCAL;
        }
    }

    public boolean isTaskPoolReady() {
        return taskGenerator != null;
    }

    public TaskGenerator taskGenerator() {
        var current = taskGenerator;
        if (current == null) throw new IllegalStateException("Bingo task pool is not ready");
        return current;
    }

    public int dailyVoteSeconds() {
        return dailyVoteSettings.seconds();
    }

    public int dailyGenesisSeconds() {
        return dailyVoteSettings.genesisSeconds();
    }

    public int dailyGenesisOptions() {
        return dailyVoteSettings.genesisOptions();
    }

    public boolean dailyRemixEnabled() {
        return dailyVoteSettings.remixEnabled();
    }

    public double dailyRemixChance() {
        return dailyVoteSettings.remixChance();
    }

    public BingoConfig getRemoteConfig(String area) {
        return remoteAreaConfigs.get(area);
    }

    @Override
    public List<String> getAreaNameList() {
        if (!remoteExecutionConfigured()) return super.getAreaNameList();
        return new ArrayList<>(remoteAreaConfigs.keySet());
    }

    private void loadAreas(File areasFolder) {
        loadMapDefinitions(
                areasFolder,
                (name, file) -> {
                    areas.put(name, new BingoArea(plugin, new BingoConfig(plugin, name)));
                });
    }

    private @Nullable YamlConfiguration loadGlobalConfig(File bingoDir) {
        File configFile = new File(bingoDir, "config.yml");
        if (!configFile.exists()) {
            try (InputStream in = plugin.getResource("bingo/config.yml")) {
                if (in != null) Files.copy(in, configFile.toPath());
            } catch (Exception e) {
                plugin.getLogger()
                        .warning(
                                LogText.formatGameLog(
                                        GameTypeEnum.Bingo,
                                        "-",
                                        MessageConfig.codeText("bingo-manager.load-1"),
                                        MessageConfig.codeText(
                                                "bingo-manager.load-global-config-1"),
                                        MessageConfig.codeText(
                                                "bingo-manager.load-global-config-2",
                                                e.getMessage())));
            }
        }
        if (!configFile.isFile()) return null;
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.load(configFile);
            BaseConfigurationFile.validateVersion(
                    config.getInt("config-version", -1), 3, "bingo/config.yml");
            return config;
        } catch (Exception failure) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            LogText.formatGameLog(
                                    GameTypeEnum.Bingo,
                                    "-",
                                    MessageConfig.codeText("bingo-manager.load-1"),
                                    MessageConfig.codeText("bingo-manager.load-global-config-1"),
                                    MessageConfig.codeText("bingo-manager.load-global-config-3")),
                            failure);
            return null;
        }
    }

    /**
     * Reads {@code cards.difficulty-weights} (EASY,MEDIUM,ADVANCED,HARD,VERY_HARD) from the bingo
     * config, defaulting to {@code [3,5,2,1,0]} (3:5:2:1 with VERY_HARD excluded).
     */
    private int[] readDifficultyWeights(YamlConfiguration config) {
        List<Integer> list = config.getIntegerList("cards.difficulty-weights");
        if (list == null || list.isEmpty()) {
            return new int[] {3, 5, 2, 1, 0};
        }
        int[] weights = new int[list.size()];
        for (int i = 0; i < list.size(); i++) weights[i] = list.get(i);
        return weights;
    }

    private void registerGlobal(Listener listener) {
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        globalListeners.add(listener);
    }

    @Override
    public void unload() {
        contentGeneration++;
        taskGenerator = null;
        configuredExecutionMode = null;
        stopOwnedAreas();
        for (Listener listener : globalListeners) {
            HandlerList.unregisterAll(listener);
        }
        globalListeners.clear();
        if (cardItemListener != null) {
            cardItemListener.unRegister();
            cardItemListener = null;
        }
        if (compassListener != null) {
            compassListener.unRegister();
            compassListener = null;
        }
        if (messageService != null) {
            messageService.close();
            messageService = null;
        }
        clearAreas();
        remoteAreaConfigs.clear();
    }

    @Override
    public boolean addArea(String name) {
        if (areas.containsKey(name) || remoteAreaConfigs.containsKey(name)) return false;

        BingoConfig bingoConfig = new BingoConfig(plugin, name);
        bingoConfig.initializeConfiguration(plugin.getFolder());
        bingoConfig.setAreaName(name);
        bingoConfig.saveOptions();

        if (remoteExecutionConfigured()) {
            return remoteAreaConfigs.putIfAbsent(name, bingoConfig) == null;
        }
        BingoArea bingoArea = areas.putIfAbsent(name, new BingoArea(plugin, bingoConfig));
        return bingoArea == null;
    }

    @Override
    public @Nullable BaseGameConfig getMapConfig(@NotNull String name) {
        return remoteExecutionConfigured() ? remoteAreaConfigs.get(name) : super.getMapConfig(name);
    }

    @Override
    public synchronized boolean canRenameArea(@NotNull String name) {
        return remoteExecutionConfigured()
                ? remoteAreaConfigs.containsKey(name)
                : super.canRenameArea(name);
    }

    @Override
    public synchronized boolean detachAreaForRename(@NotNull String name) {
        if (!remoteExecutionConfigured()) return super.detachAreaForRename(name);
        return remoteAreaConfigs.remove(name) != null;
    }

    @Override
    public synchronized boolean forceDetachAreaAfterFailedRename(@NotNull String name) {
        if (!remoteExecutionConfigured()) return super.forceDetachAreaAfterFailedRename(name);
        remoteAreaConfigs.remove(name);
        return true;
    }

    @Override
    public synchronized boolean loadAreaAfterRename(
            @NotNull String name, @NotNull String worldName) {
        if (!remoteExecutionConfigured()) return super.loadAreaAfterRename(name, worldName);
        if (remoteAreaConfigs.containsKey(name)) return false;
        BingoConfig config = new BingoConfig(plugin, name);
        config.initializeConfiguration(plugin.getFolder());
        remoteAreaConfigs.put(name, config);
        return true;
    }
}

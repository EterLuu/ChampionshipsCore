package ink.ziip.championshipscore.games.bingo;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.GamesConfig;
import ink.ziip.championshipscore.core.config.GamesConfigSnapshot.BingoRules;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.bingo.BingoArenaProvider;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.slot.ArenaSlotManager;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.games.bingo.config.BingoConfig;
import ink.ziip.championshipscore.games.bingo.config.DailyVoteSettings;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoContent;
import ink.ziip.championshipscore.games.bingo.gui.CardItemListener;
import ink.ziip.championshipscore.games.bingo.gui.CardMenuListener;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoCompassListener;
import ink.ziip.championshipscore.games.bingo.mechanics.BingoStarterKit;
import ink.ziip.championshipscore.games.bingo.runtime.BingoSlot;
import ink.ziip.championshipscore.games.bingo.task.TaskGenerator;
import ink.ziip.championshipscore.games.bingo.task.pool.TagFilterLoader;
import ink.ziip.championshipscore.games.bingo.task.pool.TagFilters;
import ink.ziip.championshipscore.games.bingo.task.pool.TaskPoolLoader;
import ink.ziip.championshipscore.games.bingo.task.pool.TaskPoolSpec;
import ink.ziip.championshipscore.games.bingo.task.pool.Tierlist;
import ink.ziip.championshipscore.games.bingo.task.pool.TierlistLoader;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.TaskImageAtlas;
import ink.ziip.championshipscore.platform.bukkit.bingo.world.BingoWorldRules;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldService;
import ink.ziip.championshipscore.platform.bukkit.world.ManagedWorldSlot;
import ink.ziip.championshipscore.protocol.GameType;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.bingo.BingoStartRequest;
import ink.ziip.championshipscore.spi.game.world.WorldExecutionMode;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.logging.Level;

/** All catalog presets compete for the same managed Bingo world slot. */
public class BingoManager extends ArenaSlotManager<BingoConfig, ArenaSlot<BingoConfig>>
        implements BingoArenaProvider {
    @Override
    public java.util.List<org.bukkit.Material> genesisItems() {
        return taskGenerator().genesisItems();
    }

    private ManagedWorldService owner;
    private ManagedWorldSlot worlds;
    private boolean loaded;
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

    private final WorldExecutionMode configuredExecutionMode;
    private volatile DailyVoteSettings dailyVoteSettings;

    private BingoRules globalRules() {
        return GamesConfig.settings(plugin).bingo().rules();
    }

    public BingoManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
        // The Core transport and its selected backend survive game configuration reloads.
        configuredExecutionMode = parseExecutionMode(CCConfig.BINGO_EXECUTION_MODE);
    }

    @Override
    public void load() {
        contentGeneration++;
        taskGenerator = null;
        File bingoDir = plugin.paths().bingoDir().toFile();
        bingoDir.mkdirs();
        var config = globalRules();
        dailyVoteSettings = DailyVoteSettings.from(config);

        loaded = true;
        boolean remote = remoteExecutionConfigured();
        if (!remote) {
            var service = plugin.getWorldManager().managedWorlds();
            var spec = GamesConfig.settings(plugin).bingo().borders();
            if (owner != service) {
                worlds =
                        service.register(
                                GameType.BINGO,
                                spec,
                                () -> ThreadLocalRandom.current().nextLong(),
                                world -> {
                                    BingoWorldRules.configure(world);
                                    BingoWorldRules.applyPhase(
                                            world,
                                            BingoWorldRules.Phase.WAITING,
                                            world.getEnvironment() == World.Environment.NORMAL);
                                });
                owner = service;
            }
            worlds.configure(spec);
            if (worlds.active() == null)
                worlds.promote()
                        .whenComplete(
                                (v, error) -> {
                                    if (error != null)
                                        plugin.getLogger()
                                                .log(
                                                        Level.SEVERE,
                                                        "Bingo generation failed",
                                                        error);
                                });
            // Global GUI listeners are execution-plane features and remain local-only.
            registerGlobal(new CardMenuListener());
            cardItemListener = new CardItemListener(plugin);
            cardItemListener.register();
            compassListener = new BingoCompassListener(plugin);
            compassListener.register();
        }

        registerPresets();

        installContent(readContent(config));
        if (!remote) TaskImageAtlas.ensureLoaded();
    }

    /** Reloads the Bingo language and objective sources after active matches have been reset. */
    public CompletionStage<Boolean> reloadContentConfiguration() {
        if (!loaded) return CompletableFuture.completedFuture(true);
        contentGeneration++;
        taskGenerator = null;
        long generation = contentGeneration;
        clearAreas();
        remoteAreaConfigs.clear();
        registerPresets();
        refreshMapInstances("bingo");

        return CompletableFuture.supplyAsync(
                        () -> {
                            var config = globalRules();

                            return readContent(config);
                        },
                        command -> Bukkit.getScheduler().runTaskAsynchronously(plugin, command))
                .thenApplyAsync(
                        content ->
                                content != null
                                        && generation == contentGeneration
                                        && loaded
                                        && installContent(content),
                        command -> Bukkit.getScheduler().runTask(plugin, command))
                .exceptionally(
                        failure -> {
                            plugin.getLogger()
                                    .log(
                                            Level.SEVERE,
                                            LogText.formatModuleLog(
                                                    "Bingo",
                                                    MessageConfig.logText(
                                                            "logs.games.Bingo.content.tag"),
                                                    MessageConfig.logText(
                                                            "logs.games.Bingo.content.reload-failed")),
                                            failure);
                            return false;
                        });
    }

    private Content readContent(@NotNull BingoRules config) {
        var tiers = TierlistLoader.load(plugin, config.cards().tierlist());
        var filters = TagFilterLoader.load(plugin, config.filters());
        TaskPoolSpec spec =
                TaskPoolLoader.load(plugin, config.cards().selected()).filtered(config.filters());
        if (remoteExecutionConfigured()) {
            int total = spec.entries().size();
            spec = RemoteBingoContent.filter(spec);
            plugin.getLogger()
                    .info(
                            LogText.formatModuleLog(
                                    "Bingo",
                                    MessageConfig.logText("logs.games.Bingo.remote-content.tag"),
                                    MessageConfig.logText(
                                            "logs.games.Bingo.remote-content.baseline",
                                            "26.3",
                                            spec.entries().size(),
                                            total - spec.entries().size())));
        }
        return new Content(
                spec,
                tiers,
                filters,
                config.cards().difficultyWeights().stream().mapToInt(Integer::intValue).toArray(),
                DailyVoteSettings.from(config));
    }

    /** Only the primary thread may resolve advancements against the Bukkit registry. */
    private boolean installContent(Content content) {
        var generator =
                new TaskGenerator(
                        content.pool().toPool(content.tiers(), plugin.getLogger()),
                        content.filters(),
                        content.weights(),
                        TaskGenerator.craftingResults(),
                        BingoStarterKit::trivialises);
        if (generator.isEmpty()) return false;
        dailyVoteSettings = content.votes();
        taskGenerator = generator;
        return true;
    }

    private void registerPresets() {
        for (var name : GamesConfig.settings(plugin).bingo().presets().keySet()) {
            if (remoteExecutionConfigured())
                remoteAreaConfigs.put(name, new BingoConfig(plugin, name));
            else
                registerMapInstances(
                        name,
                        List.of(new BingoSlot(plugin, new BingoConfig(plugin, name, worlds))));
        }
    }

    @Override
    public CompletionStage<Boolean> prepareNextRound() {
        // REMOTE has its own handoff. LOCAL must finish promoting all three dimensions first.
        return remoteExecutionConfigured()
                ? CompletableFuture.completedFuture(true)
                : worlds.awaitReady().thenApply(ready -> ready && localWorldReady());
    }

    @Override
    public boolean localWorldReady() {
        return worlds != null
                && worlds.ready()
                && getRuntimeInstances().stream()
                        .allMatch(
                                slot ->
                                        slot.getGameStageEnum() == GameStageEnum.WAITING
                                                && !slot.hasPendingPreparation());
    }

    @Override
    public void refreshMapInstances(String name) {
        if (worlds == null || remoteExecutionConfigured()) return;
        var spec = GamesConfig.settings(plugin).bingo().borders();
        worlds.configure(spec);
        if (localWorldReady()) worlds.active().borders(spec);
    }

    @Override
    public boolean remoteExecutionConfigured() {
        return configuredExecutionMode == WorldExecutionMode.REMOTE;
    }

    private static WorldExecutionMode parseExecutionMode(String value) {
        try {
            return WorldExecutionMode.valueOf(value.trim().toUpperCase());
        } catch (RuntimeException ignored) {
            return WorldExecutionMode.LOCAL;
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

    public synchronized BingoConfig getRemoteConfig(String area) {
        return renaming(area) ? null : remoteAreaConfigs.get(area);
    }

    @Override
    protected java.util.Set<String> registeredNames() {
        return remoteExecutionConfigured() ? remoteAreaConfigs.keySet() : super.registeredNames();
    }

    private void registerGlobal(Listener listener) {
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        globalListeners.add(listener);
    }

    @Override
    public void unload() {
        contentGeneration++;
        taskGenerator = null;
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
        loaded = false;
        clearAreas();
        remoteAreaConfigs.clear();
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        return false;
    }

    @Override
    public boolean canEditMap(String name) {
        return false;
    }

    @Override
    public boolean deleteArea(String name) {
        return false;
    }

    @Override
    public boolean canRenameArea(String name) {
        return false;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        return false;
    }

    @Override
    protected @Nullable BaseGameConfig registeredConfig(@NotNull String name) {
        return remoteExecutionConfigured()
                ? remoteAreaConfigs.get(name)
                : super.registeredConfig(name);
    }

    public boolean startLocalWorld(
            ink.ziip.championshipscore.spi.game.world.WorldStartRequest<ChampionshipTeam> start,
            Predicate<ArenaSlot<?>> admit) {
        if (!(start instanceof BingoStartRequest<ChampionshipTeam> request)) return false;
        var area = (BingoSlot) getArea(request.area());
        if (!localWorldReady()
                || area == null
                || area.isDisposed()
                || area.getGameStageEnum() != GameStageEnum.WAITING) return false;
        boolean started = false;
        try {
            worlds.active().borders(area.getGameConfig().worldBorder());
            area.prepareVariantForNextStart(request.variant());
            started = admit.test(area);
            return started;
        } finally {
            if (!started) area.clearPreparedVariant();
        }
    }
}

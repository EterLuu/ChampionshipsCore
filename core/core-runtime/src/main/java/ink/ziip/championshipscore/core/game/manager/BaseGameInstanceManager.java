package ink.ziip.championshipscore.core.game.manager;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.config.GameSpawnResolver;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.setup.MapSetupTarget;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.logging.LogText;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.blueprint.BinaryBlueprintCodec;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;
import ink.ziip.championshipscore.spi.world.TemplateConsumptionMode;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.logging.Level;

public abstract class BaseGameInstanceManager<T extends BaseGameInstance> extends BaseManager {
    protected final ConcurrentHashMap<String, T> areas = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<T>> instancesByMap = new ConcurrentHashMap<>();
    private final Set<String> managedWorlds = new LinkedHashSet<>();
    private long mapLoadGeneration;
    private Rename rename;

    public BaseGameInstanceManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    protected final void loadTemplateDefinitions(GameTypeEnum game, Consumer<String> register) {
        try {
            for (String name :
                    plugin.getWorldManager().templates().listMaps(game, this::invalidTemplate)) {
                try {
                    register.accept(name);
                } catch (RuntimeException failure) {
                    invalidTemplate(name, failure);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot list templates for " + game.name(), e);
        }
    }

    private void invalidTemplate(String name, Exception failure) {
        plugin.getLogger()
                .log(
                        Level.SEVERE,
                        MessageConfig.codeText("game-manager.invalid-definition", name),
                        failure);
    }

    protected final boolean createTemplateDraft(
            GameTypeEnum game, BaseGameConfig config, String world) {
        String name = config.getConfigName();
        if (name.startsWith("_")) return false;
        try {
            var id = new MapTemplateId(game, name);
            var store = plugin.getWorldManager().templates();
            return !store.exists(id)
                    && config.createTemplateDraft(
                            store.draftConfigFile(id), store.draftAssetsDir(id), world);
        } catch (IOException | IllegalArgumentException e) {
            invalidTemplate(name, e);
            return false;
        }
    }

    /** Common map-file discovery; one invalid definition does not prevent loading other maps. */
    protected final void loadMapDefinitions(File directory, BiConsumer<String, File> register) {
        if (!Files.isDirectory(directory.toPath())) return;
        List<File> files;
        try (var entries = Files.list(directory.toPath())) {
            files =
                    entries.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".yml"))
                            .sorted()
                            .map(java.nio.file.Path::toFile)
                            .toList();
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot read map definitions: " + directory, exception);
        }
        for (File file : files) {
            String filename = file.getName();
            String name = filename.substring(0, filename.length() - 4);
            try {
                register.accept(name, file);
            } catch (RuntimeException exception) {
                plugin.getLogger()
                        .log(
                                Level.SEVERE,
                                LogText.formatModuleLog(
                                        "GameManager",
                                        MessageConfig.codeText("game-manager.load-game-manager-1"),
                                        MessageConfig.codeText(
                                                "game-manager.invalid-definition", file)),
                                exception);
            }
        }
    }

    protected final void stopOwnedAreas() {
        for (T area : getRuntimeInstances()) {
            if (area.getGameStageEnum() != GameStageEnum.WAITING) area.abortAndReset();
        }
    }

    @Override
    public void unload() {
        stopOwnedAreas();
        clearAreas();
    }

    protected Set<String> registeredNames() {
        return areas.keySet();
    }

    public final synchronized List<String> getAreaNameList() {
        var names = new ArrayList<>(registeredNames());
        if (rename != null) names.removeIf(this::renaming);
        return names;
    }

    /**
     * All permanent runtime instances owned by this manager. Replicated-map managers include every
     * slot.
     */
    public synchronized Collection<T> getRuntimeInstances() {
        Set<T> instances = new LinkedHashSet<>();
        for (String name : areas.keySet())
            if (!renaming(name)) instances.addAll(ownedMapInstances(name));
        return List.copyOf(instances);
    }

    public synchronized @NotNull List<T> getMapInstances(@NotNull String name) {
        return renaming(name) ? List.of() : List.copyOf(ownedMapInstances(name));
    }

    /** Reconcile the registered pool after loading a different map revision. */
    public void refreshMapInstances(@NotNull String name) {}

    private List<T> ownedMapInstances(String name) {
        List<T> instances = instancesByMap.get(name);
        if (instances != null) return instances;
        T area = areas.get(name);
        return area == null ? List.of() : List.of(area);
    }

    /** Publishes a representative and its owned runtime slots under one manager lock. */
    protected final synchronized void registerMapInstances(String name, List<T> instances) {
        if (instances.isEmpty())
            throw new IllegalArgumentException("A map needs a runtime instance");
        instancesByMap.put(name, new ArrayList<>(instances));
        areas.put(name, instances.getFirst());
    }

    /** Builds a pool before publishing it. A failed copy must not leave earlier listeners alive. */
    protected final synchronized void createMapInstances(
            String name, int count, IntFunction<T> factory) {
        if (areas.containsKey(name))
            throw new IllegalStateException("Map already registered: " + name);
        List<T> copies = new ArrayList<>();
        growCopies(copies, Math.max(1, count), factory);
        registerMapInstances(name, copies);
    }

    /** Active copies above the new limit remain owned until they can be disposed safely. */
    protected final synchronized List<T> resizeMapInstances(
            String name, int count, IntFunction<T> factory) {
        List<T> copies = instancesByMap.get(name);
        if (copies == null) return List.of();
        int limit = Math.max(1, count);
        growCopies(copies, limit, factory);
        while (copies.size() > limit
                && copies.getLast().getGameStageEnum() == GameStageEnum.WAITING) {
            copies.getLast().dispose();
            copies.removeLast();
        }
        return List.copyOf(copies.subList(0, limit));
    }

    private void growCopies(List<T> copies, int limit, IntFunction<T> factory) {
        int originalSize = copies.size();
        try {
            while (copies.size() < limit)
                copies.add(Objects.requireNonNull(factory.apply(copies.size())));
        } catch (RuntimeException failure) {
            while (copies.size() > originalSize) {
                try {
                    copies.removeLast().dispose();
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    /**
     * Resolves the configured admin teleport anchor for a physical world. Replicated maps are
     * sorted by copy index so copy 0 is selected consistently; map name is a deterministic
     * tie-breaker for shared-world game types.
     */
    @Nullable
    public Location getWorldTeleportLocation(@NotNull String worldName) {
        return getRuntimeInstances().stream()
                .filter(instance -> worldName.equals(instance.getWorldName()))
                .sorted(
                        Comparator.comparingInt(BaseGameInstance::getCopyIndex)
                                .thenComparing(
                                        instance ->
                                                Objects.toString(
                                                        instance.getGameConfig().getConfigName(),
                                                        ""),
                                        String.CASE_INSENSITIVE_ORDER))
                .map(
                        instance -> {
                            try {
                                Location configured =
                                        GameSpawnResolver.resolve(instance.getGameConfig());
                                if (configured != null && configured.getWorld() == null) {
                                    World world = Bukkit.getWorld(instance.getWorldName());
                                    if (world != null) configured.setWorld(world);
                                }
                                return configured != null
                                        ? configured
                                        : instance.getAdminTeleportLocation();
                            } catch (RuntimeException ignored) {
                                return null;
                            }
                        })
                .filter(
                        location ->
                                location != null
                                        && location.getWorld() != null
                                        && worldName.equals(location.getWorld().getName()))
                .findFirst()
                .orElse(null);
    }

    @Nullable
    public final synchronized T getArea(String name) {
        return renaming(name) ? null : areas.get(name);
    }

    /** Draft creation and rename reserve names under the same lock, including remote maps. */
    public final synchronized boolean addArea(String name, String worldName) {
        if (renaming(name) || registeredNames().stream().anyMatch(name::equalsIgnoreCase))
            return false;
        return !EphemeralWorldClone.reserved(worldName) && createAreaDraft(name, worldName);
    }

    protected abstract boolean createAreaDraft(String name, String worldName);

    /** Refuse deletion while a lease still pins the definition or a mounted world. */
    public synchronized boolean deleteArea(String name) {
        T representative = areas.get(name);
        if (representative == null || !canEditMap(name)) return false;
        try {
            var game = representative.getGameTypeEnum();
            if (!TemplateConsumptionMode.isTemplateManaged(game)) {
                Files.deleteIfExists(representative.mapDefinition().configFile());
                detachRegistration(name);
                return true;
            }
            var id = new MapTemplateId(game, name);
            var worlds = plugin.getWorldManager();
            var store = worlds.templates();
            if (!store.exists(id) || !worlds.templateRuntime().releaseForRename(id)) return false;
            String world = representative.mapDefinition().getConfiguredWorld();
            detachRegistration(name);
            try {
                return store.deleteTemplate(id);
            } catch (IOException e) {
                if (store.exists(id)) loadAreaAfterRename(name, world);
                throw e;
            }
        } catch (IOException exception) {
            plugin.getLogger()
                    .warning(
                            MessageConfig.codeText(
                                    "base-game-instance-manager.delete-area-1",
                                    name,
                                    exception.getMessage()));
            return false;
        }
    }

    /** Map configuration used by administrative lifecycle operations such as an atomic rename. */
    @Nullable
    public final synchronized BaseGameConfig getMapConfig(@NotNull String name) {
        return renaming(name) ? null : registeredConfig(name);
    }

    protected @Nullable BaseGameConfig registeredConfig(@NotNull String name) {
        T representative = areas.get(name);
        return representative == null ? null : representative.mapDefinition();
    }

    /**
     * Only the selected map's runtime copies must be idle; another region in a shared world may
     * run.
     */
    public synchronized boolean canRenameArea(@NotNull String name) {
        return canEditMap(name);
    }

    public final boolean renamingMap(String name) {
        return renaming(name);
    }

    protected final synchronized boolean renaming(String name) {
        return rename != null
                && (rename.source.equalsIgnoreCase(name) || rename.target.equalsIgnoreCase(name));
    }

    /** Keep both names private, including the loaded replacement, until the database commits. */
    public final synchronized @Nullable Rename beginRename(String source, String target) {
        if (rename != null
                || !canRenameArea(source)
                || registeredNames().stream().anyMatch(target::equalsIgnoreCase)) return null;
        rename = new Rename(source, target);
        try {
            detachRegistration(source);
            return rename;
        } catch (RuntimeException failure) {
            rename = null;
            throw failure;
        }
    }

    public final class Rename implements AutoCloseable {
        private final String source;
        private final String target;
        private BaseGameConfig replacement;

        private Rename(String source, String target) {
            this.source = source;
            this.target = target;
        }

        public boolean loadTarget(String worldName) {
            synchronized (BaseGameInstanceManager.this) {
                if (rename != this || registeredConfig(target) != null) return false;
                try {
                    return loadAreaAfterRename(target, worldName)
                            && registeredConfig(target) != null;
                } finally {
                    // Some loaders publish the area before preloading its world can fail.
                    replacement = registeredConfig(target);
                }
            }
        }

        public void discardTarget() {
            synchronized (BaseGameInstanceManager.this) {
                if (rename == this
                        && replacement != null
                        && registeredConfig(target) == replacement) detachRegistration(target);
            }
        }

        public boolean restoreSource(String worldName) {
            synchronized (BaseGameInstanceManager.this) {
                return rename == this
                        && registeredConfig(source) == null
                        && loadAreaAfterRename(source, worldName);
            }
        }

        @Override
        public void close() {
            synchronized (BaseGameInstanceManager.this) {
                if (rename == this) rename = null;
            }
        }
    }

    protected void detachRegistration(@NotNull String name) {
        T representative = areas.get(name);
        List.copyOf(ownedMapInstances(name)).forEach(BaseGameInstance::dispose);
        onAreaDetached(name);
        areas.remove(name, representative);
    }

    /** Releases the selected map's runtime-slot index during deletion or rename. */
    protected void onAreaDetached(@NotNull String name) {
        instancesByMap.remove(name);
    }

    /** Reopen the existing definition. Renaming cannot initialize a new draft. */
    protected abstract boolean loadAreaAfterRename(@NotNull String name, @NotNull String worldName);

    /**
     * Returns the map-definition surface used by prepare. Runtime instances remain an
     * implementation detail of the game manager and are not retained by the prepare session.
     */
    @Nullable
    public SetupTarget getSetupTarget(GameTypeEnum gameType, String name) {
        demandMap(name);
        T representative = getArea(name);
        if (representative == null) return null;
        return new MapSetupTarget(plugin, gameType, name, representative.mapDefinition(), this);
    }

    public synchronized boolean canEditMap(String name) {
        if (renaming(name)) return false;
        List<T> copies = ownedMapInstances(name);
        if (copies.isEmpty()) return false;
        var schedules = plugin.getScheduleManager();
        if (schedules != null && schedules.usesMap(copies.getFirst().getGameTypeEnum(), name))
            return false;
        return copies.stream()
                .allMatch(
                        copy ->
                                !copy.isDisposed()
                                        && copy.getGameStageEnum() == GameStageEnum.WAITING
                                        && !copy.hasPendingPreparation());
    }

    public synchronized boolean bindMapWorld(String name, World world) {
        if (EphemeralWorldClone.reserved(world.getName())) return false;
        T representative = areas.get(name);
        if (representative == null || !canEditMap(name)) return false;
        boolean usedByOtherMap =
                areas.entrySet().stream()
                        .anyMatch(
                                entry ->
                                        !entry.getKey().equals(name)
                                                && world.getName()
                                                        .equals(
                                                                entry.getValue()
                                                                        .getGameConfig()
                                                                        .getConfiguredWorld()));
        if (usedByOtherMap) return false;
        var config = representative.getGameConfig();
        if (world.getName().equals(config.getConfiguredWorld()))
            return world.getName().equals(representative.getWorldName());
        String before = config.captureRuntimeConfiguration();
        boolean saved = false;
        try {
            config.bindConfiguredWorld(world.getName());
            saved =
                    world.getName().equals(representative.getWorldName())
                            && config.markPrepareDirty();
            return saved;
        } finally {
            if (!saved) config.restoreRuntimeConfiguration(before);
        }
    }

    /** Loads and takes ownership of a void arena world for this enabled game. */
    protected final boolean loadConfiguredWorld(GameTypeEnum game, BaseGameConfig config) {
        if (config.isTemplateBacked()
                || plugin.getWorldManager()
                        .published(new MapTemplateId(game, config.getConfigName()))) return true;
        String world = config.getConfiguredWorld();
        return world.isBlank() || managedWorlds.contains(world) || loadArenaWorld(world);
    }

    protected boolean loadArenaWorld(String worldName) {
        if (EphemeralWorldClone.reserved(worldName)) return false;
        if (CCConfig.lazyArenaLoading(plugin))
            registerLazy(worldName, World.Environment.NORMAL, false);
        else if (!plugin.getWorldManager().loadWorld(worldName, World.Environment.NORMAL, false))
            return false;
        managedWorlds.add(worldName);
        return true;
    }

    /** Loads and takes ownership of one vanilla-survival Bingo dimension. */
    protected boolean loadBingoWorld(String worldName, World.Environment environment) {
        if (CCConfig.lazyArenaLoading(plugin)) registerLazy(worldName, environment, true);
        else if (!plugin.getWorldManager().loadBingoWorld(worldName, environment)) return false;
        managedWorlds.add(worldName);
        return true;
    }

    private void registerLazy(String worldName, World.Environment environment, boolean bingo) {
        var worlds = plugin.getWorldManager();
        long generation = mapLoadGeneration;
        worlds.registerArena(
                worldName,
                environment,
                bingo,
                null,
                () -> generation == mapLoadGeneration && managedWorlds.contains(worldName));
    }

    /** Updates ownership after an idle map world has been renamed by the admin world command. */
    public void renameManagedWorld(String oldWorldName, String newWorldName) {
        if (managedWorlds.remove(oldWorldName)) {
            managedWorlds.add(newWorldName);
            if (CCConfig.lazyArenaLoading(plugin)) {
                plugin.getWorldManager().virtualization().forget(oldWorldName);
                registerLazy(newWorldName, World.Environment.NORMAL, false);
            }
        }
    }

    public synchronized void clearAreas() {
        mapLoadGeneration++;
        rename = null;
        getRuntimeInstances().forEach(BaseGameInstance::dispose);
        List.copyOf(areas.keySet()).forEach(this::onAreaDetached);
        instancesByMap.clear();
        areas.clear();
        for (String worldName : managedWorlds) {
            if (CCConfig.lazyArenaLoading(plugin))
                plugin.getWorldManager().virtualization().forget(worldName);
            plugin.getWorldManager().unloadWorld(worldName, true);
        }
        managedWorlds.clear();
    }

    public java.util.Map<String, BinaryBlueprintCodec.Blueprint> exportBlueprints() {
        return java.util.Map.of();
    }

    /** Materialize bundled first-install maps only on explicit admission or editor entry. */
    public void demandMap(String name) {}

    public boolean protectsWorld(String name) {
        return false;
    }

    public boolean remoteExecutionConfigured() {
        return false;
    }
}
